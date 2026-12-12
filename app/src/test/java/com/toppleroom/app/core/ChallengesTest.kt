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
    fun theSecondChallengeIsALongerRun() {
        val second = Challenges.make(listOf(floor), player, roomWith())[1]

        assertEquals(Challenges.LONG_RUN, second.start.horizontalDistanceTo(second.bell), tolerance)
        assertEquals(SurfaceKind.FLOOR, second.bellOn)
    }

    @Test
    fun aTableGivesAChallengeFromItsTopDownToTheFloor() {
        val table = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.4f)

        val made = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, table)), player, roomWith(table))

        val fromTable = made.single { it.startOn == SurfaceKind.TABLE }
        assertEquals("from the table down to the floor", fromTable.title)
        assertTrue("the start is not on the table: ${fromTable.start}", table.covers(fromTable.start.x, fromTable.start.z))
        assertEquals(0.4f, fromTable.start.y, tolerance)
        assertFalse("the bell is on the table: ${fromTable.bell}", table.covers(fromTable.bell.x, fromTable.bell.z))
        assertEquals(0f, fromTable.bell.y, tolerance)
        val run = fromTable.start.horizontalDistanceTo(fromTable.bell)
        assertTrue("the bell is $run m from the start", run in 0.7f..1.5f)
        assertEquals("it comes after the two floor challenges", 2, made.indexOf(fromTable))
    }

    @Test
    fun theStartOnFurnitureKeepsAwayFromItsEdge() {
        val table = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.4f)

        val start = Challenges.make(listOf(floor, surface(SurfaceKind.TABLE, table)), player, roomWith(table))
            .single { it.startOn == SurfaceKind.TABLE }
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
    fun furnitureTooHighForARunToSurviveTheDropIsLeftOut() {
        val cupboard = Box(1.0f..1.8f, -2.2f..-1.4f, top = 1.3f)
        val stool = Box(-1.6f..-1.0f, -2.0f..-1.4f, top = 0.4f)

        val made =
            Challenges.make(
                listOf(floor, surface(SurfaceKind.CABINET, cupboard), surface(SurfaceKind.CHAIR, stool)),
                player,
                roomWith(cupboard, stool),
            )

        assertTrue(made.none { it.startOn == SurfaceKind.CABINET })
        assertNotNull(made.singleOrNull { it.startOn == SurfaceKind.CHAIR })
    }

    @Test
    fun lowerFurnitureComesFirst() {
        val low = Box(1.0f..1.6f, -2.0f..-1.4f, top = 0.3f)
        val high = Box(-1.8f..-1.0f, -2.4f..-1.6f, top = 0.42f)

        val made =
            Challenges.make(
                listOf(floor, surface(SurfaceKind.TABLE, high), surface(SurfaceKind.BED, low)),
                player,
                roomWith(low, high),
            )

        val kinds = made.map { it.startOn }
        assertEquals(listOf(SurfaceKind.FLOOR, SurfaceKind.FLOOR, SurfaceKind.BED, SurfaceKind.TABLE), kinds)
    }

    @Test
    fun theWayAcrossTheFloorIsNeverThroughFurniture() {
        // A long low box right across where the run would otherwise go.
        val bench = Box(-3f..3f, -1.25f..-0.95f, top = 0.4f)
        val room = roomWith(bench)

        val made = Challenges.make(listOf(floor), player, room)

        for (challenge in made.filter { it.startOn == SurfaceKind.FLOOR }) {
            assertFalse(bench.covers(challenge.start.x, challenge.start.z))
            assertFalse(bench.covers(challenge.bell.x, challenge.bell.z))
            for (i in 0..40) {
                val point = Vec3.lerp(challenge.start, challenge.bell, i / 40f)
                assertFalse("the straight way crosses the bench at $point", bench.covers(point.x, point.z))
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
            for (i in 0..60) {
                val point = Vec3.lerp(challenge.start, challenge.bell, i / 60f)
                assertFalse("the run passes under the leaves at $point", leaves.covers(point.x, point.z))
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
}
