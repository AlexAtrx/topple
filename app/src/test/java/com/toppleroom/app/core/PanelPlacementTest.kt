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
    private val size = PanelSize(0.512f, 0.12f)
    private val edgeOfEmulatorView = 0.839f // it shows 40 degrees either side of the centre
    private val usual = PanelPlacement.HOMES.first()

    /** A player with eyes 1.6 m up, facing [yawDegrees] to the right of -Z and [pitchDegrees] above the horizon. */
    private fun player(pitchDegrees: Float = 0f, yawDegrees: Float = 0f, at: Vec3 = Vec3(0f, 1.6f, 0f)): Viewpoint {
        val pitch = Math.toRadians(pitchDegrees.toDouble())
        val yaw = Math.toRadians(yawDegrees.toDouble())
        val cp = kotlin.math.cos(pitch).toFloat()
        val sp = kotlin.math.sin(pitch).toFloat()
        val cy = kotlin.math.cos(yaw).toFloat()
        val sy = kotlin.math.sin(yaw).toFloat()
        val level = Vec3(sy, 0f, -cy)
        val right = Vec3(cy, 0f, sy)
        return Viewpoint(at, forward = level * cp + Vec3.UP * sp, right = right, up = Vec3.UP * cp - level * sp)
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

    private fun distanceTo(view: Viewpoint, place: Vec3) = (place - view.position).length

    private fun frame(view: Viewpoint, place: Vec3) = PanelPlacement.frameAt(view, place, size)

    @Test
    fun itFirstAppearsLowAndToTheLeftWithinReach() {
        val view = player()

        val place = PanelPlacement.placeOf(view, usual, size)

        assertEquals(PanelPlacement.RESTING_DISTANCE, distanceTo(view, place), tolerance)
        assertTrue("panel is at x=${place.x}, expected left of the player", place.x < -0.15f)
        assertTrue("panel is at y=${place.y}, expected below eye level", place.y < view.position.y - 0.15f)
        assertTrue(PanelPlacement.isInView(view, frame(view, place), edgeOfEmulatorView, edgeOfEmulatorView))
    }

    @Test
    fun itFirstAppearsInViewHoweverThePlayerHoldsTheirHead() {
        for (pitch in listOf(-75f, -45f, -20f, 0f, 20f)) {
            val view = player(pitch)

            val place = PanelPlacement.placeOf(view, usual, size)

            assertTrue("looking $pitch degrees up", PanelPlacement.isInView(view, frame(view, place), edgeOfEmulatorView, edgeOfEmulatorView))
        }
    }

    @Test
    fun whileThePlayerLooksAroundALittleItStaysExactlyWhereItIs() {
        val place = PanelPlacement.placeOf(player(), usual, size)

        for ((pitch, yaw) in listOf(-8f to 0f, 6f to 0f, 0f to 5f, 0f to -5f, -6f to 4f)) {
            assertEquals("after turning $yaw and nodding $pitch", place, PanelPlacement.follow(player(pitch, yaw), place, size))
        }
    }

    @Test
    fun aGlanceToEitherSideWhileLookingDownAtTheFloorLeavesItAlone() {
        // How the game is mostly played: looking down at a table or the floor.
        val place = PanelPlacement.placeOf(player(pitchDegrees = -33f), usual, size)

        for (yaw in listOf(-8f, 8f)) {
            assertEquals("after a glance of $yaw degrees", place, PanelPlacement.follow(player(-33f, yaw), place, size))
        }
        for (pitch in listOf(-41f, -25f)) {
            assertEquals("after looking $pitch degrees up", place, PanelPlacement.follow(player(pitch), place, size))
        }
    }

    @Test
    fun whenThePlayerTurnsAwayItIsDrawnAlongByTheEdgeOfTheirView() {
        val place = PanelPlacement.placeOf(player(), usual, size)
        val turned = player(yawDegrees = 90f)

        val followed = PanelPlacement.follow(turned, place, size)

        val seen = turned.sees(followed)!!
        val leash = PanelPlacement.leashAt(distanceTo(turned, followed), size)
        assertEquals("it trails on the side the player turned away from", -leash.right, seen.right, tolerance)
        assertEquals(distanceTo(player(), place), distanceTo(turned, followed), tolerance)
        assertTrue(PanelPlacement.isInView(turned, frame(turned, followed), edgeOfEmulatorView, edgeOfEmulatorView))
    }

    @Test
    fun evenFromBehindThePlayerItComesRound() {
        val view = player()
        val behind = Vec3(0.4f, 1.3f, 1.2f)

        val followed = PanelPlacement.follow(view, behind, size)

        assertEquals(PanelPlacement.leashAt(distanceTo(view, followed), size).right, view.sees(followed)!!.right, tolerance)
        assertTrue(PanelPlacement.isInView(view, frame(view, followed), edgeOfEmulatorView, edgeOfEmulatorView))
    }

    @Test
    fun whenThePlayerStepsBackItComesAlongSoTheButtonsStayLargeEnough() {
        val place = PanelPlacement.placeOf(player(), usual, size)
        val steppedBack = player(at = Vec3(0f, 1.6f, 2.5f))

        val followed = PanelPlacement.follow(steppedBack, place, size)

        assertEquals(PanelPlacement.FARTHEST, distanceTo(steppedBack, followed), tolerance)
        assertTrue(PanelPlacement.isInView(steppedBack, frame(steppedBack, followed), edgeOfEmulatorView, edgeOfEmulatorView))
    }

    @Test
    fun whenThePlayerWalksIntoItItBacksOff() {
        val place = PanelPlacement.placeOf(player(), usual, size)
        val closeUp = player(at = Vec3(-0.2f, 1.6f, -0.6f))

        val followed = PanelPlacement.follow(closeUp, place, size)

        assertEquals(PanelPlacement.NEAREST, distanceTo(closeUp, followed), tolerance)
    }

    @Test
    fun lookingDownAtTheFloorDrawsItDownIntoView() {
        val place = PanelPlacement.placeOf(player(), usual, size)
        val lookingDown = player(pitchDegrees = -65f)

        val followed = PanelPlacement.follow(lookingDown, place, size)

        // As high in the view as the leash lets it be, or a little lower when it is also off to
        // the side, where a corner would otherwise poke out.
        val up = lookingDown.sees(followed)!!.up
        val leash = PanelPlacement.leashAt(distanceTo(lookingDown, followed), size).up
        assertTrue("it sits $up above the centre of view, the leash is $leash", up > leash * 0.7f && up <= leash + tolerance)
        assertTrue(PanelPlacement.isInView(lookingDown, frame(lookingDown, followed), edgeOfEmulatorView, edgeOfEmulatorView))
        assertTrue("panel went down to y=${followed.y}", followed.y < place.y)
    }

    @Test
    fun draggedIntoACornerOfTheViewAllOfItStaysInsideAtEveryDistance() {
        val topOfAWideRecording = 0.716f // a 16:9 recording shows about 35.6 degrees up and down
        for (pitch in listOf(-60f, -25f, 0f)) {
            val view = player(pitchDegrees = pitch)
            for (distance in listOf(0.4f, PanelPlacement.NEAREST, PanelPlacement.RESTING_DISTANCE, PanelPlacement.FARTHEST)) {
                for ((right, up) in listOf(2f to 2f, -2f to 2f, 2f to -2f, -2f to -2f)) {
                    val farOut = view.position + (view.forward + view.right * right + view.up * up).normalized() * distance

                    val kept = PanelPlacement.follow(view, farOut, size, reach = distance)

                    assertTrue(
                        "looking $pitch up, $distance m away, dragged toward ($right, $up)",
                        PanelPlacement.isInView(view, frame(view, kept), edgeOfEmulatorView - 0.04f, topOfAWideRecording),
                    )
                }
            }
        }
    }

    @Test
    fun aNearerPanelIsKeptCloserToTheMiddleBecauseItLooksLarger() {
        val near = PanelPlacement.leashAt(PanelPlacement.NEAREST, size)
        val far = PanelPlacement.leashAt(PanelPlacement.FARTHEST, size)

        assertTrue(near.right < far.right)
        assertTrue(near.up < far.up)
    }

    @Test
    fun onceDrawnAlongItStaysPutAgain() {
        val turned = player(yawDegrees = 70f)
        val followed = PanelPlacement.follow(turned, PanelPlacement.placeOf(player(), usual, size), size)

        assertEquals(followed, PanelPlacement.follow(turned, followed, size))
        assertEquals(followed, PanelPlacement.follow(player(yawDegrees = 62f), followed, size))
    }

    @Test
    fun thePanelFacesTheEyesSquarelyAndStandsUpright() {
        val view = player(pitchDegrees = -30f, yawDegrees = 40f)
        val place = PanelPlacement.placeOf(view, usual, size)

        val frame = frame(view, place)

        assertEquals(1f, frame.facing.dot((view.position - place).normalized()), tolerance)
        assertEquals("its top edge is level", 0f, frame.across.y, tolerance)
        assertEquals(0f, frame.across.dot(frame.upward), tolerance)
        assertTrue("it is not upside down", frame.upward.y > 0.5f)
    }

    @Test
    fun itsRealSizeIsFixedUntilItHasToComeVeryClose() {
        assertEquals(PanelPlacement.scaleAt(PanelPlacement.NEAREST), PanelPlacement.scaleAt(PanelPlacement.FARTHEST), tolerance)
        // Closer than that it shrinks in step, so it looks no larger than at its nearest usual place.
        val near = 0.4f
        assertEquals(
            PanelPlacement.scaleAt(PanelPlacement.NEAREST) / PanelPlacement.NEAREST,
            PanelPlacement.scaleAt(near) / near,
            tolerance,
        )
    }

    @Test
    fun aPanelBehindAWallCannotBeReached() {
        val view = player()
        val place = view.position + Vec3(0f, -0.2f, -1f)

        assertFalse(PanelPlacement.isReachable(view, frame(view, place), 0f, roomWith(wallAhead(0.5f))))
        assertTrue(PanelPlacement.isReachable(view, frame(view, place), 0f, roomWith(wallAhead(1.5f))))
        assertEquals(1f, PanelPlacement.hiddenShare(view, frame(view, place), roomWith(wallAhead(0.5f))), tolerance)
        assertEquals(0f, PanelPlacement.hiddenShare(view, frame(view, place), emptyRoom), tolerance)
    }

    @Test
    fun somethingCoveringOnlyACornerOfThePanelStillBlocksIt() {
        val view = player()
        val place = view.position + Vec3(0f, 0f, -1f)
        val frame = frame(view, place)
        // A shelf whose edge reaches just past the panel's left edge, half way to the panel.
        val shelf = RoomSight { from, to ->
            val span = to - from
            val t = (-0.5f - from.z) / span.z
            val crossing = from + span * t
            if (t in 0f..1f && crossing.x < -frame.width / 4f + 0.01f) t * span.length else null
        }

        assertFalse(PanelPlacement.isReachable(view, frame, 0f, shelf))
        val hidden = PanelPlacement.hiddenShare(view, frame, shelf)
        assertTrue("$hidden of the panel is hidden", hidden > 0f && hidden < 0.5f)
    }

    @Test
    fun aWallAheadBringsThePanelCloserOnTheSameLine() {
        val view = player()
        val place = PanelPlacement.placeOf(view, usual, size)
        val room = roomWith(wallAhead(0.7f))
        assertFalse(PanelPlacement.isReachable(view, frame(view, place), 0f, room))

        val reach = PanelPlacement.reachToward(view, place, size, room)

        assertTrue("it can float $reach m out", reach < distanceTo(view, place) && reach >= PanelPlacement.COMFORTABLE)
        val nearer = PanelPlacement.follow(view, place, size, reach)
        assertEquals(reach, distanceTo(view, nearer), tolerance)
        assertTrue(PanelPlacement.isReachable(view, frame(view, nearer), 0f, room))
        // Still on the line from the eyes to where it was.
        assertEquals(1f, (nearer - view.position).normalized().dot((place - view.position).normalized()), tolerance)
    }

    @Test
    fun aWallCloseOnTheLeftMakesTheRightHandPlaceTheBest() {
        val view = player()
        val room = roomWith(wallOnTheLeft(0.15f))
        assertFalse(PanelPlacement.isReachable(view, frame(view, PanelPlacement.placeOf(view, usual, size)), 0f, room))

        val best = PanelPlacement.bestHome(view, size, room)

        assertNotNull(best)
        val place = PanelPlacement.placeOf(view, best!!, size)
        assertTrue("panel is at x=${place.x}, expected right of the player", place.x > 0.1f)
        assertTrue(PanelPlacement.isReachable(view, frame(view, place), 0f, room))
        assertTrue(PanelPlacement.isInView(view, frame(view, place), edgeOfEmulatorView, edgeOfEmulatorView))
    }

    @Test
    fun inAnOpenRoomTheUsualPlaceIsTheBest() {
        assertEquals(usual, PanelPlacement.bestHome(player(), size, emptyRoom))
    }

    @Test
    fun boxedInOnAllSidesNoPlaceIsClearAndItComesAsCloseAsItCan() {
        val view = player()
        val place = PanelPlacement.placeOf(view, usual, size)
        val closet = RoomSight { from, to -> if ((to - from).length > 0.2f) 0.2f else null }

        assertNull(PanelPlacement.bestHome(view, size, closet))
        assertEquals(PanelPlacement.CLOSEST, PanelPlacement.reachToward(view, place, size, closet), tolerance)
    }
}

class PanelFollowerTest {
    private val tolerance = 1e-3f
    private val frame = 1f / 72f
    private val edgeOfEmulatorView = 0.839f
    private val usual = PanelPlacement.HOMES.first()

    private fun player(pitchDegrees: Float = 0f, yawDegrees: Float = 0f, at: Vec3 = Vec3(0f, 1.6f, 0f)): Viewpoint {
        val pitch = Math.toRadians(pitchDegrees.toDouble())
        val yaw = Math.toRadians(yawDegrees.toDouble())
        val cp = kotlin.math.cos(pitch).toFloat()
        val sp = kotlin.math.sin(pitch).toFloat()
        val cy = kotlin.math.cos(yaw).toFloat()
        val sy = kotlin.math.sin(yaw).toFloat()
        val level = Vec3(sy, 0f, -cy)
        return Viewpoint(at, forward = level * cp + Vec3.UP * sp, right = Vec3(cy, 0f, sy), up = Vec3.UP * cp - level * sp)
    }

    private val emptyRoom = RoomSight { _, _ -> null }

    /** Everything farther than [metres] from the eyes is behind something. */
    private fun closet(metres: Float) = RoomSight { from, to -> if ((to - from).length > metres) metres else null }

    /** Lets [seconds] pass with the player holding still at [view]. */
    private fun PanelFollower.wait(view: Viewpoint, seconds: Float): Vec3 {
        var place = step(view, frame)
        repeat((seconds / frame).toInt()) { place = step(view, frame) }
        return place
    }

    private fun inView(follower: PanelFollower, view: Viewpoint, place: Vec3) =
        PanelPlacement.isInView(view, PanelPlacement.frameAt(view, place, follower.size), edgeOfEmulatorView, edgeOfEmulatorView)

    @Test
    fun itStartsAtItsUsualPlace() {
        val follower = PanelFollower(emptyRoom)
        val view = player(pitchDegrees = -30f)

        val place = follower.step(view, frame)

        assertEquals(PanelPlacement.placeOf(view, usual, follower.size), place)
        assertFalse(follower.isReturning)
    }

    @Test
    fun glancesAroundNeverMoveIt() {
        val follower = PanelFollower(emptyRoom)
        val start = follower.step(player(-30f), frame)

        for (i in 0 until 600) {
            val yaw = 8f * kotlin.math.sin(i / 40f)
            val pitch = -30f + 6f * kotlin.math.sin(i / 25f)
            assertEquals("frame $i", start, follower.step(player(pitch, yaw), frame))
        }
    }

    @Test
    fun afterATurnItEndsUpInItsUsualPlaceBesideThePlayerAndStopsThere() {
        val follower = PanelFollower(emptyRoom)
        follower.step(player(-30f), frame)
        val turned = player(-30f, yawDegrees = 90f)

        val place = follower.wait(turned, seconds = 2f)

        assertEquals(0f, (place - PanelPlacement.placeOf(turned, usual, follower.size)).length, tolerance)
        assertFalse("it should have stopped by now", follower.isReturning)
        assertEquals(place, follower.wait(turned, seconds = 1f))
    }

    @Test
    fun itHasMostlyArrivedWithinASecond() {
        val follower = PanelFollower(emptyRoom)
        follower.step(player(-30f), frame)
        val turned = player(-30f, yawDegrees = 120f)

        val place = follower.wait(turned, seconds = 1f)

        val left = (place - PanelPlacement.placeOf(turned, usual, follower.size)).length
        assertTrue("still $left m from its place a second after the turn", left < 0.05f)
    }

    @Test
    fun whileThePlayerKeepsTurningItNeverLeavesTheirView() {
        val follower = PanelFollower(emptyRoom)
        follower.step(player(-30f), frame)

        for (i in 1..300) { // 120 degrees a second for a little over four seconds
            val view = player(-30f, yawDegrees = i * 120f * frame)
            assertTrue("frame $i", inView(follower, view, follower.step(view, frame)))
        }
    }

    @Test
    fun afterSteppingBackItComesAlongToItsUsualDistance() {
        val follower = PanelFollower(emptyRoom)
        follower.step(player(-30f), frame)
        val steppedBack = player(-30f, at = Vec3(0f, 1.6f, 2.5f))

        val place = follower.wait(steppedBack, seconds = 2f)

        assertEquals(PanelPlacement.RESTING_DISTANCE, (place - steppedBack.position).length, tolerance)
        assertTrue(inView(follower, steppedBack, place))
    }

    @Test
    fun withAWallWhereItUsuallyRestsItTakesAnotherPlace() {
        val wallOnTheLeft = RoomSight { from, to ->
            val span = to - from
            val t = (-0.15f - from.x) / span.x
            if (span.x < 0f && t in 0f..1f) t * span.length else null
        }
        val follower = PanelFollower(wallOnTheLeft)
        val view = player()

        val place = follower.wait(view, seconds = 1f)

        assertTrue("panel is at x=${place.x}, expected right of the player", place.x > 0.1f)
        assertTrue(PanelPlacement.isReachable(view, PanelPlacement.frameAt(view, place, follower.size), 0f, wallOnTheLeft))
    }

    @Test
    fun withNoPlaceClearItComesCloserAndGoesBackOutWhenThereIsRoomAgain() {
        var boxedIn = true
        val room = RoomSight { from, to -> if (boxedIn) closet(0.5f).firstObstacle(from, to) else null }
        val follower = PanelFollower(room)
        val view = player()

        val close = follower.wait(view, seconds = 1.5f)

        val distance = (close - view.position).length
        assertTrue("it floats $distance m away in a closet half a metre deep", distance < 0.5f)
        assertTrue(PanelPlacement.isReachable(view, PanelPlacement.frameAt(view, close, follower.size), 0f, room))

        boxedIn = false
        val out = follower.wait(view, seconds = 3f)

        assertEquals(0f, (out - PanelPlacement.placeOf(view, usual, follower.size)).length, tolerance)
        assertEquals(PanelPlacement.FARTHEST, follower.reach, tolerance)
    }

    @Test
    fun aHeldPanelStaysWhereItWasPutUntilLetGo() {
        val follower = PanelFollower(emptyRoom)
        val view = player()
        follower.step(view, frame)
        val far = Vec3(0f, 1f, -6f)

        follower.hold(far)
        assertEquals(far, follower.wait(player(yawDegrees = 90f), seconds = 1f))

        follower.release()
        val back = follower.wait(view, seconds = 2f)
        assertEquals(0f, (back - PanelPlacement.placeOf(view, usual, follower.size)).length, tolerance)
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
