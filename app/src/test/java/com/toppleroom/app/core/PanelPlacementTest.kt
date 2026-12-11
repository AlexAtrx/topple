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
    private val size = PanelSize(0.5f, 0.14f)
    private val farthest = PanelPlacement.DISTANCES.first()
    private val nearest = PanelPlacement.DISTANCES.last()

    /** A player with eyes 1.6 m up, looking along -Z, [pitchDegrees] above the horizon. */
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

    /** A wall standing [metres] in front of the player. */
    private fun wallAhead(metres: Float) = Vec3(0f, 0f, -metres) to Vec3(0f, 0f, 1f)

    @Test
    fun thePanelSitsAtTheTopOfTheViewInTheMiddle() {
        for (pitch in listOf(-70f, -30f, 0f, 25f)) {
            val view = player(pitch)

            val seen = view.sees(PanelPlacement.frameAt(view, farthest, size).centre)

            assertNotNull(seen)
            assertEquals("looking $pitch degrees up", 0f, seen!!.right, tolerance)
            assertEquals("looking $pitch degrees up", PanelPlacement.ABOVE_CENTRE, seen.up, tolerance)
        }
    }

    @Test
    fun thePanelFacesTheEyesSquarely() {
        val view = player(pitchDegrees = -30f)

        val frame = PanelPlacement.frameAt(view, farthest, size)

        val toEyes = (view.position - frame.centre).normalized()
        assertEquals(1f, frame.facing.dot(toEyes), tolerance)
        assertEquals(0f, frame.across.dot(frame.upward), tolerance)
    }

    @Test
    fun thePanelLooksTheSameSizeAtEveryDistance() {
        val view = player()

        for (distance in PanelPlacement.DISTANCES) {
            val frame = PanelPlacement.frameAt(view, distance, size)
            assertEquals(PanelPlacement.HALF_WIDTH, frame.width / 2f / distance, tolerance)
            assertEquals(size.height / size.width, frame.height / frame.width, tolerance)
        }
    }

    @Test
    fun allOfThePanelFitsTheEmulatorsWindowAndAWideRecording() {
        val view = player(pitchDegrees = -20f)
        val sideOfWindow = 0.839f // the emulator shows 40 degrees either side of the centre
        val topOfRecording = 0.716f // a 16:9 recording shows about 35.6 degrees above it

        val frame = PanelPlacement.frameAt(view, farthest, size)

        for ((u, v) in listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)) {
            val seen = view.sees(frame.pointAt(u, v))!!
            assertTrue("corner ($u, $v) is at $seen", abs(seen.right) < sideOfWindow && seen.up < topOfRecording)
            assertTrue("corner ($u, $v) is at $seen, not in the upper part of the view", seen.up > 0.3f)
        }
    }

    @Test
    fun whereItHangsFromTheHeadMatchesWhereItIsInTheRoom() {
        // The entity is placed by an offset from the head; pinches are worked out from the frame
        // in the room. The two must describe the same place.
        val view = player(pitchDegrees = -40f, at = Vec3(1f, 1.5f, 2f))
        val offset = PanelPlacement.offsetAt(farthest)

        val hung = view.position + view.right * offset.x + view.up * offset.y - view.forward * offset.z

        val frame = PanelPlacement.frameAt(view, farthest, size)
        assertEquals(0f, (hung - frame.centre).length, tolerance)
    }

    @Test
    fun inAnOpenRoomThePanelFloatsAsFarOutAsItGoes() {
        assertEquals(farthest, PanelPlacement.distanceFor(player(), size, emptyRoom), tolerance)
    }

    @Test
    fun aWallCloseAheadBringsThePanelNearer() {
        val view = player()
        val room = roomWith(wallAhead(0.4f))

        val distance = PanelPlacement.distanceFor(view, size, room)

        assertTrue("panel floats $distance m out with a wall 0.4 m ahead", distance < farthest && distance > nearest)
        assertTrue(PanelPlacement.isReachable(view, PanelPlacement.frameAt(view, distance, size), 0f, room))
        assertFalse(PanelPlacement.isReachable(view, PanelPlacement.frameAt(view, farthest, size), 0f, room))
    }

    @Test
    fun withTheFaceAgainstAWallThePanelComesAsCloseAsItCan() {
        assertEquals(nearest, PanelPlacement.distanceFor(player(), size, roomWith(wallAhead(0.1f))), tolerance)
    }

    @Test
    fun somethingCoveringOnlyACornerOfThePanelStillBlocksIt() {
        val view = player()
        val frame = PanelPlacement.frameAt(view, farthest, size)
        // A shelf whose edge reaches just past the panel's left edge, half way to the panel.
        val halfWay = frame.centre.z / 2f
        val shelf = RoomSight { from, to ->
            val span = to - from
            val t = (halfWay - from.z) / span.z
            val crossing = from + span * t
            if (t in 0f..1f && crossing.x < -frame.width / 4f + 0.01f) t * span.length else null
        }

        assertFalse(PanelPlacement.isReachable(view, frame, 0f, shelf))
        val hidden = PanelPlacement.hiddenShare(view, frame, shelf)
        assertTrue("$hidden of the panel is hidden", hidden > 0f && hidden < 0.5f)
    }

    @Test
    fun aWallRightBehindThePanelIsTooTightButOneFartherBackIsFine() {
        val view = player()
        val frame = PanelPlacement.frameAt(view, farthest, size)
        // The panel leans to face the eyes, so its bottom edge is the part farthest from the player.
        val behind = -frame.pointAt(0f, -1.2f).z

        assertFalse(PanelPlacement.isReachable(view, frame, PanelPlacement.CLEARANCE, roomWith(wallAhead(behind + 0.01f))))
        assertTrue(PanelPlacement.isReachable(view, frame, PanelPlacement.CLEARANCE, roomWith(wallAhead(behind + 0.1f))))
    }

    @Test
    fun howMuchOfThePanelIsHidden() {
        val view = player()
        val frame = PanelPlacement.frameAt(view, farthest, size)

        assertEquals(0f, PanelPlacement.hiddenShare(view, frame, emptyRoom), tolerance)
        assertEquals(1f, PanelPlacement.hiddenShare(view, frame, roomWith(wallAhead(0.2f))), tolerance)
    }
}

class PanelFrameTest {
    private val tolerance = 1e-4f
    private val frame = PanelFrame.upright(Vec3(1f, 1.5f, -2f), yawDegrees = 0f, width = 0.4f, height = 0.2f)

    private fun assertClose(expected: Vec3, actual: Vec3) {
        assertEquals("x of $actual", expected.x, actual.x, tolerance)
        assertEquals("y of $actual", expected.y, actual.y, tolerance)
        assertEquals("z of $actual", expected.z, actual.z, tolerance)
    }

    @Test
    fun cornersOfAPanelFacingThePlayer() {
        assertClose(Vec3(0f, 0f, 1f), frame.facing)
        assertClose(Vec3(0.8f, 1.4f, -2f), frame.pointAt(-1f, -1f))
        assertClose(Vec3(1.2f, 1.6f, -2f), frame.pointAt(1f, 1f))
        assertClose(frame.centre, frame.pointAt(0f, 0f))
    }

    @Test
    fun aPanelTurnedAQuarterRunsFrontToBack() {
        val turned = PanelFrame.upright(frame.centre, yawDegrees = 90f, width = 0.4f, height = 0.2f)

        assertClose(Vec3(1f, 0f, 0f), turned.facing)
        // Read from its front (from +X), its left edge is nearer to +Z.
        assertClose(Vec3(1f, 1.5f, -1.8f), turned.pointAt(-1f, 0f))
        assertClose(Vec3(1f, 1.5f, -2.2f), turned.pointAt(1f, 0f))
    }

    @Test
    fun aLineOfSightThroughThePanelSaysWhereItMeetsIt() {
        val eye = Vec3(1f, 1.5f, 0f)

        val middle = frame.crossing(eye, frame.centre)!!
        assertEquals(2f, middle.distance, tolerance)
        assertEquals(0f, middle.u, tolerance)
        assertEquals(0f, middle.v, tolerance)

        val corner = frame.crossing(eye, frame.pointAt(0.9f, -0.8f))!!
        assertEquals(0.9f, corner.u, tolerance)
        assertEquals(-0.8f, corner.v, tolerance)
    }

    @Test
    fun aPointHalfWayThereGivesTheSameAnswer() {
        // The pinch stopped on something in front; the line is followed on to the panel.
        val eye = Vec3(1f, 1.5f, 0f)
        val halfWay = Vec3.lerp(eye, frame.pointAt(-0.5f, 0.5f), 0.5f)

        val met = frame.crossing(eye, halfWay)!!

        assertEquals(-0.5f, met.u, tolerance)
        assertEquals(0.5f, met.v, tolerance)
        assertTrue(met.distance > (halfWay - eye).length)
    }

    @Test
    fun aLineOfSightBesideOrAwayFromThePanelMissesIt() {
        val eye = Vec3(1f, 1.5f, 0f)

        assertNull(frame.crossing(eye, frame.pointAt(1.6f, 0f)))
        assertNull(frame.crossing(eye, frame.pointAt(0f, 2f)))
        assertNull("the panel is behind this line of sight", frame.crossing(eye, Vec3(1f, 1.5f, 1f)))
    }

    @Test
    fun aLineJustPastTheEdgeCountsOnlyWithinTheMargin() {
        val eye = Vec3(1f, 1.5f, 0f)

        assertNotNull(frame.crossing(eye, frame.pointAt(1.05f, 0f), margin = 0.1f))
        assertNull(frame.crossing(eye, frame.pointAt(1.05f, 0f), margin = 0f))
    }

    @Test
    fun aLeaningPanelIsMeasuredAlongItsOwnEdges() {
        // Leaning back 45 degrees: its top edge is farther from the player and higher.
        val lean = 0.70710677f
        val leaning = PanelFrame(Vec3(0f, 1f, -1f), across = Vec3(1f, 0f, 0f), upward = Vec3(0f, lean, -lean), width = 0.4f, height = 0.2f)
        val eye = Vec3(0f, 2f, 0f)

        val top = leaning.crossing(eye, leaning.pointAt(0f, 1f))!!

        assertEquals(0f, top.u, tolerance)
        assertEquals(1f, top.v, tolerance)
        assertClose(Vec3(0f, 1f + 0.1f * lean, -1f - 0.1f * lean), leaning.pointAt(0f, 1f))
    }
}

class PanelPartsTest {
    private val tolerance = 1e-4f

    private fun bar() =
        PanelParts().apply {
            resize(1000f, 200f)
            place("status", 40f, 20f, 960f, 90f)
            place("Go", 40f, 110f, 160f, 180f)
            place("Reset", 180f, 110f, 340f, 180f)
        }

    @Test
    fun theMiddleOfAPartInPanelCoordinates() {
        val (u, v) = bar().middleOf("Go")!!

        // x 100 of 1000 is a fifth of the way across; y 145 of 200 is below the middle.
        assertEquals(-0.8f, u, tolerance)
        assertEquals(-0.45f, v, tolerance)
    }

    @Test
    fun aPinchOnAButtonFindsIt() {
        val parts = bar()
        val (u, v) = parts.middleOf("Reset")!!

        assertEquals("Reset", parts.buttonAt(u, v, setOf("Go", "Reset")))
    }

    @Test
    fun aPinchJustOutsideAButtonStillCountsAndTheNearerButtonWins() {
        val parts = bar()
        // x 168: 8 pixels right of Go, 12 left of Reset.
        val u = 168f / 1000f * 2f - 1f
        val v = 1f - 145f / 200f * 2f

        assertEquals("Go", parts.buttonAt(u, v, setOf("Go", "Reset")))
    }

    @Test
    fun aPinchOnTheTextOrOnNothingFindsNoButton() {
        val parts = bar()
        val (u, v) = parts.middleOf("status")!!

        assertNull(parts.buttonAt(u, v, setOf("Go", "Reset")))
        assertNull(parts.buttonAt(0.9f, -0.45f, setOf("Go", "Reset")))
    }

    @Test
    fun nothingIsFoundBeforeThePanelIsLaidOut() {
        assertNull(PanelParts().buttonAt(0f, 0f, setOf("Go")))
        assertNull(PanelParts().middleOf("Go"))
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
