package com.toppleroom.app.core

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengesTest {
    private val tolerance = 1e-3f

    /** A box of furniture: its top is level at [top] over the rectangle, and [flat] says whether the scan finds it smooth. */
    private class Box(val x: ClosedFloatingPointRange<Float>, val z: ClosedFloatingPointRange<Float>, val top: Float, val flat: Boolean = true) {
        fun covers(px: Float, pz: Float) = px in x && pz in z

        fun corners() =
            listOf(
                Vec3(x.start, top, z.start),
                Vec3(x.endInclusive, top, z.start),
                Vec3(x.endInclusive, top, z.endInclusive),
                Vec3(x.start, top, z.endInclusive),
            )
    }

    /** A room with a floor at height 0 and some boxes standing on it. Looking down finds the highest top below the eye. */
    private fun roomWith(vararg boxes: Box) = RoomProbe { x, z, fromHeight ->
        val box = boxes.filter { it.covers(x, z) && it.top <= fromHeight }.maxByOrNull { it.top }
        if (box != null) Ground(box.top, box.flat) else Ground(0f, true)
    }

    private val floor = LevelSurface(SurfaceKind.FLOOR, listOf(Vec3(-5f, 0f, -5f), Vec3(5f, 0f, -5f), Vec3(5f, 0f, 5f), Vec3(-5f, 0f, 5f)))

    /** Standing at the origin, eyes 1.6 m up, looking along -Z and a little down. */
    private val player =
        Viewpoint(Vec3(0f, 1.6f, 0f), forward = Vec3(0f, -0.5f, -0.866f), right = Vec3(1f, 0f, 0f), up = Vec3(0f, 0.866f, -0.5f))

    private fun surface(kind: SurfaceKind, box: Box) = LevelSurface(kind, box.corners())

    @Test
    fun inAnEmptyRoomTheFirstChallengeIsAShortRunAcrossTheFloorInFrontOfThePlayer() {
        val first = Challenges.make(listOf(floor), player, roomWith()).first()

        assertEquals(SurfaceKind.FLOOR, first.startOn)
        assertEquals(SurfaceKind.FLOOR, first.bellOn)
        assertEquals(Challenges.SHORT_RUN, first.start.horizontalDistanceTo(first.bell), tolerance)
        assertTrue("the start is at z=${first.start.z}, expected in front of the player", first.start.z < -0.5f)
        assertTrue("the bell is at z=${first.bell.z}, expected in front of the player", first.bell.z < -0.3f)
        assertEquals(0f, first.start.y, tolerance)
        assertEquals("along the floor", first.title)
    }

    @Test
    fun inAnOpenRoomEveryFloorChallengeIsLaidOutWhereThePlayerCanSeeAllOfIt() {
        val made = Challenges.make(listOf(floor), player, roomWith())

        for (challenge in made) {
            for (point in listOf(challenge.start, challenge.bell)) {
                val seen = player.sees(point)
                assertNotNull("$point is behind the player", seen)
                assertTrue("$point is at $seen in the view", abs(seen!!.right) <= 0.65f && abs(seen.up) <= 0.65f)
            }
        }
    }

    @Test
    fun whenNothingInViewIsFreeAChallengeIsStillFound() {
        // Furniture fills everything the player is looking at; the floor to their sides is free.
        val clutter = Box(-1.2f..1.2f, -6f..-0.4f, top = 0.5f)

        val made = Challenges.make(listOf(floor), player, roomWith(clutter))

        assertTrue("no challenge although the floor to either side is open", made.isNotEmpty())
        assertFalse(clutter.covers(made.first().start.x, made.first().start.z))
    }

    @Test
    fun theSecondChallengeIsALongerRun() {
        val second = Challenges.make(listOf(floor), player, roomWith())[1]

        assertEquals(Challenges.LONG_RUN, second.start.horizontalDistanceTo(second.bell), tolerance)
        assertEquals(SurfaceKind.FLOOR, second.bellOn)
    }

    @Test
    fun aLowTableGivesAChallengeFromItsTopDownToTheFloor() {
        val table = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.2f)

        val made = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, table)), player, roomWith(table))

        val fromTable = made.single { it.startOn == SurfaceKind.TABLE && it.dropsDown }
        assertEquals("from the table down to the floor", fromTable.title)
        assertEquals("dominoes fall that far by themselves", 0f, fromTable.chute, 0f)
        assertTrue("the start is not on the table: ${fromTable.start}", table.covers(fromTable.start.x, fromTable.start.z))
        assertEquals(0.2f, fromTable.start.y, tolerance)
        assertFalse("the bell is on the table: ${fromTable.bell}", table.covers(fromTable.bell.x, fromTable.bell.z))
        assertEquals(0f, fromTable.bell.y, tolerance)
        val run = fromTable.start.horizontalDistanceTo(fromTable.bell)
        assertTrue("the bell is $run m from the start", run in 0.7f..1.5f)
        assertEquals("it comes after the floor challenges", made.count { it.startOn == SurfaceKind.FLOOR }, made.indexOf(fromTable))
    }

    @Test
    fun aHigherTableGivesAChallengeDownAChute() {
        val table = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.4f)
        val room = roomWith(table)

        val made = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, table)), player, room)

        val fromTable = made.single { it.startOn == SurfaceKind.TABLE && it.dropsDown }
        assertEquals("from the table down to the floor", fromTable.title)
        assertTrue("the start is not on the table: ${fromTable.start}", table.covers(fromTable.start.x, fromTable.start.z))
        assertEquals(0.4f, fromTable.start.y, tolerance)
        assertEquals(0f, fromTable.bell.y, tolerance)
        // The straight line from the start to the bell gets a chute, the one the challenge counted on.
        val line = Slides.plan(RunPlan().apply { add(fromTable.start); add(fromTable.bell) }.dominoDrops(), room)
        val chute = line.slides.single()
        assertEquals(fromTable.chute, chute.catcherAlong - chute.pusherAlong, 0.02f)
        assertTrue("no dominoes after the catcher", line.drops.indexOf(chute.catcher) < line.drops.lastIndex)
        assertEquals("it comes after the floor challenges", made.count { it.startOn == SurfaceKind.FLOOR }, made.indexOf(fromTable))
    }

    @Test
    fun theStartOnFurnitureKeepsAwayFromItsEdge() {
        val table = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.4f)

        val start = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, table)), player, roomWith(table))
            .single { it.startOn == SurfaceKind.TABLE && it.dropsDown }
            .start

        assertTrue(start.x - 1.0f >= 0.07f && 1.6f - start.x >= 0.07f)
        assertTrue(-1.4f - start.z >= 0.07f && start.z + 2.0f >= 0.07f)
    }

    @Test
    fun aBumpySurfaceLikeAMattressIsNotUsed() {
        val mattress = Box(-2.0f..-0.5f, -3.0f..-1.0f, top = 0.45f, flat = false)

        val made = Challenges.make(listOf(floor, surface(SurfaceKind.BED, mattress)), player, roomWith(mattress))

        assertTrue(made.none { it.startOn == SurfaceKind.BED })
    }

    @Test
    fun aSurfaceTheScanDoesNotFindWhereTheLabelSaysIsNotUsed() {
        // The headset recognised a table top at 0.7 m, but the scan has nothing there.
        val ghost = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.7f)

        val made = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, ghost)), player, roomWith())

        assertTrue(made.none { it.startOn == SurfaceKind.TABLE })
    }

    @Test
    fun furnitureTooHighForAChuteIsLeftOutAndNoChuteComesOffACushion() {
        val cupboard = Box(1.0f..1.8f, -2.2f..-1.4f, top = 1.3f)
        val stool = Box(-1.6f..-1.0f, -2.0f..-1.4f, top = 0.4f)

        val made =
            Challenges.make(
                listOf(floor, surface(SurfaceKind.CABINET, cupboard), surface(SurfaceKind.CHAIR, stool)),
                player,
                roomWith(cupboard, stool),
            )

        assertTrue(made.none { it.startOn == SurfaceKind.CABINET })
        assertTrue(made.none { it.startOn == SurfaceKind.CHAIR })
    }

    @Test
    fun lowerFurnitureComesFirst() {
        val low = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.2f)
        val high = Box(-1.8f..-1.0f, -2.4f..-1.6f, top = 0.42f)

        val made =
            Challenges.make(
                listOf(floor, surface(SurfaceKind.TABLE, high), surface(SurfaceKind.BED, low)),
                player,
                roomWith(low, high),
            )

        val kinds = made.filter { it.bellOn == SurfaceKind.FLOOR }.map { it.startOn }
        assertEquals("the floor first", SurfaceKind.FLOOR, kinds.first())
        assertEquals(listOf(SurfaceKind.BED, SurfaceKind.TABLE), kinds.filter { it != SurfaceKind.FLOOR })
        assertEquals("furniture after every floor challenge", kinds.sortedBy { it != SurfaceKind.FLOOR }, kinds)
    }

    @Test
    fun theWayAcrossTheFloorIsNeverThroughFurniture() {
        // A long low box right across where the run would otherwise go.
        val bench = Box(-3f..3f, -1.25f..-0.95f, top = 0.4f)
        val room = roomWith(bench)

        val made = Challenges.make(listOf(floor), player, room)

        for (challenge in made) {
            assertFalse(bench.covers(challenge.start.x, challenge.start.z))
            assertFalse(bench.covers(challenge.bell.x, challenge.bell.z))
            for ((a, b) in (listOf(challenge.start) + challenge.via + challenge.bell).zipWithNext()) {
                for (i in 0..40) {
                    val point = Vec3.lerp(a, b, i / 40f)
                    assertFalse("the way crosses the bench at $point", bench.covers(point.x, point.z))
                }
            }
        }
        assertTrue(made.isNotEmpty())
    }

    @Test
    fun theWayDownFromATableDoesNotLeadOverOtherFurniture() {
        val table = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.4f)
        // A chest on the floor on the side of the table nearest the player.
        val chest = Box(0.9f..1.7f, -1.3f..-0.9f, top = 0.3f)
        val room = roomWith(table, chest)

        val fromTable = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, table)), player, room)
            .singleOrNull { it.startOn == SurfaceKind.TABLE }

        assertNotNull(fromTable)
        for (i in 0..40) {
            val point = Vec3.lerp(fromTable!!.start, fromTable.bell, i / 40f)
            assertFalse("the way down crosses the chest at $point", chest.covers(point.x, point.z))
        }
    }

    @Test
    fun aRunIsNotLedThroughAPlaceWhereNoDominoCouldStand() {
        // Low leaves of a plant: the floor under them is flat and bare, but nothing fits there.
        val leaves = Box(0.2f..0.6f, -3f..0f, top = 0f)
        val room =
            object : RoomProbe {
                override fun below(x: Float, z: Float, fromHeight: Float) = Ground(0f, true)

                override fun standsAt(x: Float, z: Float, height: Float, yawDegrees: Float) = !leaves.covers(x, z)
            }

        val made = Challenges.make(listOf(floor), player, room)

        assertTrue(made.isNotEmpty())
        for (challenge in made) {
            for ((a, b) in (listOf(challenge.start) + challenge.via + challenge.bell).zipWithNext()) {
                for (i in 0..60) {
                    val point = Vec3.lerp(a, b, i / 60f)
                    assertFalse("the run passes under the leaves at $point", leaves.covers(point.x, point.z))
                }
            }
        }
    }

    @Test
    fun aCurtainHangingAtTheEdgeOfATableSendsTheRunOffAnotherEdge() {
        val table = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.4f)
        // A curtain along the side of the table nearest the player. Looking down beside it shows
        // bare floor; only a line of sight through it shows it is there.
        val curtainZ = -1.35f
        val room =
            object : RoomProbe {
                private val ground = roomWith(table)

                override fun below(x: Float, z: Float, fromHeight: Float) = ground.below(x, z, fromHeight)

                override fun isOpen(from: Vec3, to: Vec3): Boolean {
                    val crosses = (from.z - curtainZ) * (to.z - curtainZ) < 0f
                    val t = (curtainZ - from.z) / (to.z - from.z)
                    return !(crosses && (from.x + (to.x - from.x) * t) in 0.5f..2.1f)
                }
            }

        val fromTable = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, table)), player, room)
            .singleOrNull { it.startOn == SurfaceKind.TABLE }

        assertNotNull("with three other edges free there should still be a way down", fromTable)
        assertTrue("the bell is at z=${fromTable!!.bell.z}, behind the curtain", fromTable.bell.z < curtainZ)
    }

    @Test
    fun aChairLegAcrossTheFloorTurnsTheRunAnotherWay() {
        // Something thin standing on the floor that looking down between the steps would miss.
        val room =
            object : RoomProbe {
                override fun below(x: Float, z: Float, fromHeight: Float) = Ground(0f, true)

                override fun isOpen(from: Vec3, to: Vec3): Boolean {
                    val crosses = (from.x - 0.3f) * (to.x - 0.3f) < 0f
                    return !crosses
                }
            }

        val made = Challenges.make(listOf(floor), player, room)

        assertTrue(made.isNotEmpty())
        for (challenge in made) {
            assertFalse("the run crosses the leg", (challenge.start.x - 0.3f) * (challenge.bell.x - 0.3f) < 0f)
        }
    }

    @Test
    fun somethingInTheWayGivesAChallengeAroundTheCorner() {
        // A low divider running away from the player, a little to their right.
        val divider = Box(-0.2f..0.2f, -2.6f..-1.4f, top = 0.3f)
        val room = roomWith(divider)

        val made = Challenges.make(listOf(floor), player, room)

        val corner = made.single { it.via.isNotEmpty() }
        assertEquals("around the corner on the floor", corner.title)
        assertEquals("it comes after the two straight runs", 2, made.indexOf(corner))
        // The straight way is blocked...
        assertTrue((0..60).any { i -> Vec3.lerp(corner.start, corner.bell, i / 60f).let { divider.covers(it.x, it.z) } })
        // ...and the way by the corner is not.
        val way = listOf(corner.start) + corner.via + corner.bell
        for ((a, b) in way.zipWithNext()) {
            for (i in 0..60) {
                val point = Vec3.lerp(a, b, i / 60f)
                assertFalse("the way round crosses the divider at $point", divider.covers(point.x, point.z))
            }
        }
        assertTrue("it is ${corner.length} m by the corner", corner.length > corner.start.horizontalDistanceTo(corner.bell))
    }

    @Test
    fun aPlaceInsideOrUnderFurnitureIsNotOpenFloor() {
        // Tall enough that looking down from knee height would start inside it.
        val sofa = Box(-3f..3f, -1.4f..-0.8f, top = 0.6f)
        val room = roomWith(sofa)

        val made = Challenges.make(listOf(floor), player, room)

        for (challenge in made) {
            for (point in listOf(challenge.start, challenge.bell) + challenge.via) {
                assertFalse("$point is inside the sofa", sofa.covers(point.x, point.z))
            }
        }
    }

    @Test
    fun inAnEmptyRoomThereIsNoCornerToGoRound() {
        assertTrue(Challenges.make(listOf(floor), player, roomWith()).none { it.via.isNotEmpty() })
    }

    @Test
    fun aChallengeSaysWhichRecognisedSurfacesItUses() {
        val table = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.4f)
        val named = listOf(floor.copy(id = "the-floor"), surface(SurfaceKind.TABLE, table).copy(id = "the-table"))

        val made = Challenges.make(named, player, roomWith(table))

        assertEquals(listOf("the-floor"), made.first().surfaces)
        assertEquals(listOf("the-table", "the-floor"), made.single { it.startOn == SurfaceKind.TABLE }.surfaces)
    }

    @Test
    fun starsForRingingTheBellForATidyRunAndForAShowyOne() {
        val task = Challenge(Vec3(0f, 0f, 0f), SurfaceKind.FLOOR, Vec3(1.2f, 0f, 0f), SurfaceKind.FLOOR)
        val showy = Stars.showy(task)

        // 1.2 m at 5 cm a domino is 24; half as many again is 36.
        assertEquals(36, showy)
        assertEquals(0, Stars.earned(rang = false, untouched = 0, reached = 50, showy = showy))
        assertEquals(1, Stars.earned(rang = true, untouched = 3, reached = 50, showy = showy))
        assertEquals(2, Stars.earned(rang = true, untouched = 0, reached = 24, showy = showy))
        assertEquals(3, Stars.earned(rang = true, untouched = 0, reached = 36, showy = showy))
    }

    @Test
    fun theLengthOfAChallengeFollowsItsCorners() {
        val straight = Challenge(Vec3(0f, 0f, 0f), SurfaceKind.FLOOR, Vec3(2f, 0f, 0f), SurfaceKind.FLOOR)
        val bent = straight.copy(via = listOf(Vec3(1f, 0f, 1f)))

        assertEquals(2f, straight.length, tolerance)
        assertEquals(2.828f, bent.length, tolerance)
        assertTrue(Stars.showy(bent) > Stars.showy(straight))
    }

    @Test
    fun aDropIsMeasuredAlongTheGroundNotThroughTheAir() {
        val down = Challenge(Vec3(0f, 0.4f, 0f), SurfaceKind.TABLE, Vec3(1f, 0f, 0f), SurfaceKind.FLOOR)

        assertEquals(1f, down.length, tolerance)
        assertEquals("from the table down to the floor", down.title)
    }

    @Test
    fun withNoScanThereAreNoChallenges() {
        assertTrue(Challenges.make(listOf(floor), player, RoomProbe { _, _, _ -> null }).isEmpty())
    }

    @Test
    fun withoutARecognisedFloorTheGroundUnderThePlayerCounts() {
        val made = Challenges.make(emptyList(), player, roomWith())

        assertEquals(SurfaceKind.FLOOR, made.first().startOn)
    }

    @Test
    fun labelsBecomeKindsOnlyForThingsSomethingCanStandOn() {
        assertEquals(SurfaceKind.TABLE, SurfaceKind.of("TABLE"))
        assertEquals(SurfaceKind.LEDGE, SurfaceKind.of("UNKNOWN"))
        assertNull(SurfaceKind.of("WALL"))
        assertNull(SurfaceKind.of("CEILING"))
    }

    @Test
    fun theMiddleOfASurfaceIsTheMiddleOfItsCorners() {
        val table = surface(SurfaceKind.TABLE, Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.4f))

        assertTrue(abs(table.centre.x - 1.3f) < tolerance && abs(table.centre.z + 1.7f) < tolerance)
        assertEquals(0.4f, table.height, tolerance)
    }

    @Test
    fun aLongLowCabinetGivesARunAlongItsTop() {
        // Too high to fall from, but a fine place to build on.
        val cabinet = Box(1.0f..2.6f, -2.2f..-1.6f, top = 0.55f)

        val made = Challenges.make(listOf(floor, LevelSurface(SurfaceKind.CABINET, cabinet.corners(), "cab")), player, roomWith(cabinet))

        val along = made.single { it.startOn == SurfaceKind.CABINET && !it.dropsDown }
        assertEquals("along the cabinet", along.title)
        assertEquals(SurfaceKind.CABINET, along.bellOn)
        assertFalse(along.dropsDown)
        for (point in listOf(along.start, along.bell)) {
            assertTrue("$point is not on the cabinet", cabinet.covers(point.x, point.z))
            assertEquals(0.55f, point.y, tolerance)
        }
        assertEquals(0.6f, along.length, tolerance)
        assertEquals("it lights up the cabinet and nothing else", listOf("cab"), along.surfaces)
        assertTrue("it comes after the floor challenges", made.indexOf(along) >= made.count { it.startOn == SurfaceKind.FLOOR })
    }

    @Test
    fun aTableAcrossTheRoomIsTooFarToBuildAlong() {
        val far = Box(4.0f..5.6f, -5.6f..-5.0f, top = 0.7f)

        val made = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, far)), player, roomWith(far))

        assertTrue(made.none { it.startOn == SurfaceKind.TABLE && !it.dropsDown })
    }

    @Test
    fun noRunGoesAlongTheTopOfABedOrASofa() {
        // Flat as far as the scan can tell, but soft.
        val bed = Box(1.0f..3.0f, -3.0f..-1.4f, top = 0.6f)
        val sofa = Box(-3.0f..-1.0f, -2.6f..-1.8f, top = 0.45f)

        val made =
            Challenges.make(
                listOf(floor, surface(SurfaceKind.BED, bed), surface(SurfaceKind.SOFA, sofa)),
                player,
                roomWith(bed, sofa),
            )

        assertTrue(made.none { !it.dropsDown && it.startOn != SurfaceKind.FLOOR })
    }

    @Test
    fun aTopThePlayerCannotLookDownOnIsNoPlaceToBuild() {
        val shelf = Box(1.0f..2.6f, -2.2f..-1.6f, top = 1.4f)

        val made = Challenges.make(listOf(floor, surface(SurfaceKind.CABINET, shelf)), player, roomWith(shelf))

        assertTrue(made.none { it.startOn == SurfaceKind.CABINET })
    }

    @Test
    fun onTheBoardTheFirstChallengeRunsAcrossTheMiddleOfIt() {
        val (board, viewer) = boardAndViewer()

        val first = Challenges.onBoard(board.surface(), viewer, boardOnly(board)).first()

        assertEquals("along the board", first.title)
        assertEquals(SurfaceKind.BOARD, first.startOn)
        assertEquals(SurfaceKind.BOARD, first.bellOn)
        assertEquals(0.45f, first.length, tolerance)
        val way = first.bell - first.start
        assertEquals("it runs straight across the view", 0f, way.dot(board.ahead), 0.02f)
        assertTrue("it runs from left to right", way.dot(board.across) > 0f)
        assertEquals(board.centre.y, first.start.y, tolerance)
        assertEquals(listOf(BoardPlace.ID), first.surfaces)
    }

    @Test
    fun theSecondChallengeOnTheBoardIsLongerAndSlants() {
        val (board, viewer) = boardAndViewer()

        val second = Challenges.onBoard(board.surface(), viewer, boardOnly(board))[1]

        assertEquals(0.7f, second.length, tolerance)
        assertTrue("it does not slant", kotlin.math.abs((second.bell - second.start).dot(board.ahead)) > 0.1f)
    }

    @Test
    fun everyChallengeOnTheBoardStaysOnItAwayFromItsEdgesAndInView() {
        val (board, viewer) = boardAndViewer()

        val made = Challenges.onBoard(board.surface(), viewer, boardOnly(board))

        assertEquals(2, made.size)
        for (challenge in made) {
            for (point in listOf(challenge.start, challenge.bell)) {
                val offset = point - board.centre
                assertTrue("$point is near the edge", kotlin.math.abs(offset.dot(board.across)) <= BoardPlace.WIDTH / 2f - 0.07f)
                assertTrue("$point is near the edge", kotlin.math.abs(offset.dot(board.ahead)) <= BoardPlace.DEPTH / 2f - 0.07f)
                val seen = viewer.sees(point)
                assertNotNull(seen)
                assertTrue("$point is at $seen in the view", abs(seen!!.right) <= 0.65f && abs(seen.up) <= 0.65f)
            }
        }
    }

    /** The board in front of a player at the origin, and that player looking down at it. */
    private fun boardAndViewer(): Pair<BoardPlace, Viewpoint> {
        val level = Viewpoint(Vec3(0f, 1.6f, 0f), forward = Vec3(0f, 0f, -1f), right = Vec3(1f, 0f, 0f), up = Vec3(0f, 1f, 0f))
        val board = BoardPlace.inFrontOf(level)
        val forward = (board.centre - level.position).normalized()
        val right = Vec3(1f, 0f, 0f)
        return board to Viewpoint(level.position, forward, right, right.cross(forward))
    }

    /** A room that is nothing but the board: its top where it is, and nothing at all anywhere else. */
    private fun boardOnly(board: BoardPlace) = RoomProbe { x, z, fromHeight ->
        val offset = Vec3(x, board.centre.y, z) - board.centre
        val onIt = abs(offset.dot(board.across)) <= BoardPlace.WIDTH / 2f && abs(offset.dot(board.ahead)) <= BoardPlace.DEPTH / 2f
        if (onIt && board.centre.y <= fromHeight) Ground(board.centre.y, true) else null
    }
    @Test
    fun theStartAndTheBellAreWhereThePlayerCanSeeThemPastTheFurniture() {
        // A wardrobe right in front of the player hides the floor behind it.
        val wardrobe = Box(-0.6f..0.6f, -1.15f..-0.95f, top = 2.0f)
        val room = roomSeenWith(wardrobe)

        val first = Challenges.make(listOf(floor), player, room).first()

        for (point in listOf(first.start, first.bell)) {
            val top = Vec3(point.x, point.y + 0.06f, point.z)
            assertTrue("$point is hidden behind the wardrobe", room.isOpen(player.position, top))
            val seen = player.sees(point)
            assertTrue("$point is out of view at $seen", seen != null && abs(seen.right) <= 0.65f && abs(seen.up) <= 0.65f)
        }
    }

    /** Like [roomWith], but its boxes also stand in the way of a line of sight, as the scan does. */
    private fun roomSeenWith(vararg boxes: Box): RoomProbe {
        val ground = roomWith(*boxes)
        return object : RoomProbe {
            override fun below(x: Float, z: Float, fromHeight: Float) = ground.below(x, z, fromHeight)

            override fun isOpen(from: Vec3, to: Vec3) = boxes.none { crosses(from, to, it) }
        }
    }

    /** True when the straight line from [from] to [to] passes through [box], from the floor to its top. */
    private fun crosses(from: Vec3, to: Vec3, box: Box): Boolean {
        val start = floatArrayOf(from.x, from.y, from.z)
        val way = floatArrayOf(to.x - from.x, to.y - from.y, to.z - from.z)
        val low = floatArrayOf(box.x.start, 0f, box.z.start)
        val high = floatArrayOf(box.x.endInclusive, box.top, box.z.endInclusive)
        var enter = 0f
        var leave = 1f
        for (axis in 0..2) {
            if (abs(way[axis]) < 1e-9f) {
                if (start[axis] < low[axis] || start[axis] > high[axis]) return false
                continue
            }
            val a = (low[axis] - start[axis]) / way[axis]
            val b = (high[axis] - start[axis]) / way[axis]
            enter = maxOf(enter, minOf(a, b))
            leave = minOf(leave, maxOf(a, b))
            if (enter > leave) return false
        }
        return true
    }
}
