package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideTest {
    /** A table 0.6 m high, its near edge at z = -0.5, in a room with the floor at 0. */
    private val table = Box(-0.5f..0.5f, -1.0f..-0.5f, top = 0.6f)

    private class Box(val x: ClosedFloatingPointRange<Float>, val z: ClosedFloatingPointRange<Float>, val top: Float) {
        fun covers(px: Float, pz: Float) = px in x && pz in z
    }

    private fun roomWith(vararg boxes: Box) = RoomProbe { x, z, fromHeight ->
        val box = boxes.filter { it.covers(x, z) && it.top <= fromHeight }.maxByOrNull { it.top }
        Ground(box?.top ?: 0f, true)
    }

    /** Dominoes every 5 cm straight along +z from [fromZ] to [toZ], dropped from just above the table. */
    private fun line(fromZ: Float, toZ: Float, dropFrom: Float = 0.72f): List<DominoDrop> {
        val count = ((toZ - fromZ) / DominoSpec.SPACING).toInt()
        return (0..count).map { DominoDrop(0f, fromZ + it * DominoSpec.SPACING, dropFrom, 0f) }
    }

    private val south = Vec3(0f, 0f, 1f)
    private val slide = Slide(Vec3(0f, 0.6f, -0.5f), south, top = 0.6f, bottom = 0f)

    @Test
    fun theChuteRunsFromALevelLandingDownAndOutAlongTheFloor() {
        val profile = slide.profile

        assertEquals(slide.landingStart to 0.6f + Slide.PLANK, profile.first())
        assertEquals(0f to 0.6f + Slide.PLANK, profile[1])
        assertEquals(Slide.PLANK, profile.last().second, 1e-5f)
        assertEquals(profile.last().second, profile[profile.size - 2].second, 1e-5f)
        for ((a, b) in profile.zipWithNext()) {
            assertTrue("the chute goes back at $a to $b", b.first > a.first)
            assertTrue("the chute climbs at $a to $b", b.second <= a.second + 1e-6f)
        }
        val (s1, y1) = profile[1]
        val (s2, y2) = profile[2]
        assertEquals(Slide.SLOPE_DEGREES, Math.toDegrees(atan2((y1 - y2).toDouble(), (s2 - s1).toDouble())).toFloat(), 0.01f)
    }

    @Test
    fun theCurveAtTheBottomEasesTheSlopeOutStepByStep() {
        val angles =
            slide.profile.zipWithNext().drop(1).map { (a, b) ->
                Math.toDegrees(atan2((a.second - b.second).toDouble(), (b.first - a.first).toDouble())).toFloat()
            }
        for ((steeper, gentler) in angles.zipWithNext()) assertTrue("$angles do not ease out", gentler < steeper + 1e-3f)
        assertEquals(0f, angles.last(), 1e-3f)
    }

    @Test
    fun theBallWaitsOnTheLandingJustShortOfTheEdge() {
        assertEquals(0.6f + Slide.PLANK + Slide.BALL_RADIUS, slide.ball.y, 1e-5f)
        assertEquals(-0.5f - Slide.BALL_RADIUS - Slide.BALL_SHORT_OF_EDGE, slide.ball.z, 1e-5f)
        assertTrue("the ball overhangs the back of the landing", slide.ball.z - Slide.BALL_RADIUS > -0.5f + slide.landingStart)
    }

    @Test
    fun thePusherStandsOnTopBehindTheLandingAndTheCatcherOnTheFloorBeyondTheRunOut() {
        val pusher = slide.pusher
        val catcher = slide.catcher

        assertEquals(0.6f + RunPlan.DROP_CLEARANCE, pusher.fromHeight, 1e-5f)
        assertTrue(pusher.z + DominoSpec.THICKNESS / 2f < -0.5f + slide.landingStart)
        assertEquals(RunPlan.DROP_CLEARANCE, catcher.fromHeight, 1e-5f)
        assertTrue(catcher.z - DominoSpec.THICKNESS / 2f > -0.5f + slide.runOutEnd)
        assertEquals(0f, pusher.yawDegrees, 1e-4f)
        assertEquals(0f, catcher.yawDegrees, 1e-4f)
    }

    @Test
    fun theBoardsLieAlongTheRunningSurfaceWithRailsOnEitherSide() {
        val planks = slide.planks
        val profile = slide.profile
        assertEquals(3 * (profile.size - 1), planks.size)
        planks.chunked(3).forEachIndexed { i, (board, left, right) ->
            val (s0, y0) = profile[i]
            val (s1, y1) = profile[i + 1]
            val pitch = Math.toRadians(board.pitchDegrees.toDouble())
            // The middle of the board's top face lies on the running surface between the two points.
            val topAlong = (board.centre.z + 0.5f) + (sin(pitch) * Slide.PLANK / 2f).toFloat()
            val topHeight = board.centre.y + (cos(pitch) * Slide.PLANK / 2f).toFloat()
            val t = (topAlong - s0) / (s1 - s0)
            assertTrue("board $i is off its stretch", t in 0f..1f)
            assertEquals("board $i is not on the running surface", y0 + (y1 - y0) * t, topHeight, 1e-4f)
            val stretch = kotlin.math.sqrt((s1 - s0) * (s1 - s0) + (y1 - y0) * (y1 - y0))
            assertTrue("board $i is ${board.length} long for $stretch", board.length >= stretch && board.length <= stretch + 2 * Slide.OVERLAP + 1e-5f)
            for (rail in listOf(left, right)) {
                assertEquals(Slide.INNER / 2f + Slide.RAIL / 2f, abs(rail.centre.x), 1e-5f)
                assertEquals(board.pitchDegrees, rail.pitchDegrees, 1e-5f)
            }
        }
        assertTrue("the ball does not fit between the rails", Slide.INNER > 2 * Slide.BALL_RADIUS)
    }

    @Test
    fun aLineThatDropsOffTheTableGetsAChuteAtItsEdge() {
        val drops = line(-0.9f, 1.5f)

        val planned = Slides.plan(drops, roomWith(table))

        val chute = planned.slides.single()
        assertEquals(-0.5f, chute.edge.z, 0.002f)
        assertEquals(0.6f, chute.top, 1e-5f)
        assertEquals(0f, chute.bottom, 1e-5f)
        assertEquals(1f, chute.heading.z, 1e-5f)
        // The pusher and the catcher stand in the line, in order, and nothing else is near them.
        val zs = planned.drops.map { it.z }
        assertEquals(zs.sorted(), zs)
        val pusher = chute.pusher
        val catcher = chute.catcher
        assertTrue(planned.drops.contains(pusher))
        assertTrue(planned.drops.contains(catcher))
        for (drop in planned.drops - pusher - catcher) {
            assertTrue("a domino at ${drop.z} is in the chute's way", drop.z < pusher.z - 0.6f * DominoSpec.SPACING + 1e-4f || drop.z > catcher.z + 0.6f * DominoSpec.SPACING - 1e-4f)
        }
        // Far from the chute the line is as it was.
        assertEquals(drops.first(), planned.drops.first())
        assertEquals(drops.last(), planned.drops.last())
        // Before the pusher the gaps stay small enough for the run to carry on.
        val beforePusher = planned.drops.indexOf(pusher)
        assertTrue(pusher.z - planned.drops[beforePusher - 1].z < 1.7f * DominoSpec.SPACING)
        assertTrue(planned.drops[beforePusher + 2].z - catcher.z < 1.7f * DominoSpec.SPACING)
    }

    @Test
    fun aSmallDropIsLeftToTheDominoes() {
        val frame = Box(-0.5f..0.5f, -1.0f..-0.5f, top = 0.19f)
        val drops = line(-0.9f, 1.0f, dropFrom = 0.31f)

        val planned = Slides.plan(drops, roomWith(frame))

        assertTrue(planned.slides.isEmpty())
        assertEquals(drops, planned.drops)
    }

    @Test
    fun aDropTooBigGetsNoChute() {
        val cupboard = Box(-0.5f..0.5f, -1.0f..-0.5f, top = 1.3f)

        assertTrue(Slides.plan(line(-0.9f, 1.5f, dropFrom = 1.42f), roomWith(cupboard)).slides.isEmpty())
    }

    @Test
    fun noChuteWhereSomethingStandsOnTheFloorItWouldComeDownOn() {
        // Too low to be a drop of its own.
        val crate = Box(-0.3f..0.3f, 0.1f..0.4f, top = 0.1f)

        val planned = Slides.plan(line(-0.9f, 1.5f), roomWith(table, crate))

        assertTrue(planned.slides.isEmpty())
        assertFalse(Slides.fits(slide, roomWith(table, crate)))
    }

    @Test
    fun aLineThatEndsJustPastTheEdgeGetsAChuteButNoCatcher() {
        val planned = Slides.plan(line(-0.9f, -0.3f), roomWith(table))

        val chute = planned.slides.single()
        assertTrue(planned.drops.contains(chute.pusher))
        assertFalse(planned.drops.contains(chute.catcher))
        assertEquals(chute.pusher, planned.drops.last())
    }

    @Test
    fun aLineThatStaysOnTheFloorIsLeftAlone() {
        val drops = line(0f, 2f, dropFrom = 0.12f)

        val planned = Slides.plan(drops, roomWith(table))

        assertTrue(planned.slides.isEmpty())
        assertEquals(drops, planned.drops)
    }

    @Test
    fun noChuteOverSomethingThatWouldPokeIntoItsUnderside() {
        // A chest that reaches up under the slope, a little out from the table.
        val chest = Box(-0.3f..0.3f, -0.4f..-0.15f, top = 0.45f)

        assertFalse(Slides.fits(slide, roomWith(table, chest)))
        assertTrue(Slides.fits(slide, roomWith(table)))
    }

    @Test
    fun theRunningSurfaceIsLevelOnTheLandingAndAtTheFloorAtTheEnd() {
        assertEquals(0.6f + Slide.PLANK, slide.surfaceAt(-0.05f), 1e-5f)
        assertEquals(Slide.PLANK, slide.surfaceAt(slide.runOutEnd - 0.01f), 1e-5f)
        val halfway = slide.slopeEnd / 2f
        assertEquals(0.6f + Slide.PLANK - halfway * kotlin.math.tan(Math.toRadians(35.0)).toFloat(), slide.surfaceAt(halfway), 1e-4f)
    }

    @Test
    fun aRoundedEdgeIsMeasuredFromTheLevelTopAndTheLevelFloorEitherSideOfIt() {
        // The scan rounds the table's edge off over 6 cm: neither top nor floor, and not level.
        val rounded =
            RoomProbe { x, z, fromHeight ->
                when {
                    x !in -0.5f..0.5f || z !in -1.0f..-0.44f -> Ground(0f, true)
                    z > -0.5f -> Ground(0.45f, false)
                    fromHeight >= 0.6f -> Ground(0.6f, true)
                    else -> Ground(0f, true)
                }
            }

        val chute = Slides.plan(line(-0.9f, 1.5f), rounded).slides.single()

        assertEquals(0.6f, chute.top, 1e-5f)
        assertEquals(0f, chute.bottom, 1e-5f)
        assertEquals(-0.5f, chute.edge.z, 0.003f)
    }

    @Test
    fun aRefusedDropSaysWhy() {
        val cupboard = Box(-0.5f..0.5f, -1.0f..-0.5f, top = 1.3f)
        val crate = Box(-0.3f..0.3f, 0.1f..0.4f, top = 0.1f)

        val tooHigh = Slides.plan(line(-0.9f, 1.5f, dropFrom = 1.42f), roomWith(cupboard)).refused.single()
        val noRoom = Slides.plan(line(-0.9f, 1.5f), roomWith(table, crate)).refused.single()

        assertEquals(Slides.Why.TOO_HIGH, tooHigh.why)
        assertEquals(Slides.Why.NO_ROOM, noRoom.why)
        assertTrue(Slides.plan(line(-0.9f, 1.5f), roomWith(table)).refused.isEmpty())
    }
}
