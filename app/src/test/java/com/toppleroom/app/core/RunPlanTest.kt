package com.toppleroom.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunPlanTest {
    private val tolerance = 1e-3f

    @Test
    fun oneSpotGivesNoDominoesYet() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0.7f, -1f))

        assertTrue(plan.dominoDrops().isEmpty())
    }

    @Test
    fun twoSpotsGiveALineBetweenThem() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0.7f, -1f))
        plan.add(Vec3(0.5f, 0.7f, -1f))

        val drops = plan.dominoDrops(spacing = 0.05f)

        assertEquals(11, drops.size)
        assertEquals(0f, drops.first().x, tolerance)
        assertEquals(0.5f, drops.last().x, tolerance)
        drops.forEach { assertEquals(90f, it.yawDegrees, tolerance) } // travelling along +X
    }

    @Test
    fun aSpotOnTopOfThePreviousOneIsIgnored() {
        val plan = RunPlan()
        assertTrue(plan.add(Vec3(0f, 0f, 0f)))

        assertFalse(plan.add(Vec3(0.01f, 0f, 0f)))
        assertEquals(1, plan.waypoints.size)
    }

    @Test
    fun undoRemovesTheLastSpotAndReportsWhenThereIsNothingLeft() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.add(Vec3(1f, 0f, 0f))

        assertTrue(plan.undo())
        assertEquals(listOf(Vec3(0f, 0f, 0f)), plan.waypoints)
        assertTrue(plan.undo())
        assertFalse(plan.undo())
        assertTrue(plan.isEmpty)
    }

    @Test
    fun aLegFromTableToFloorDropsEveryDominoFromAboveTheTable() {
        // If the drop started at the interpolated height, dominoes near the floor end of the leg
        // would start below the table top and end up underneath it.
        val table = Vec3(0f, 0.72f, -1f)
        val floor = Vec3(1f, 0f, -1f)
        val plan = RunPlan()
        plan.add(table)
        plan.add(floor)

        val drops = plan.dominoDrops(spacing = 0.1f)

        assertTrue(drops.isNotEmpty())
        drops.forEach { assertEquals(0.72f + RunPlan.DROP_CLEARANCE, it.fromHeight, tolerance) }
    }

    @Test
    fun dropHeightsComeDownOnlyAfterTheLineHasLeftTheHigherSurface() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0.72f, 0f)) // table
        plan.add(Vec3(0.5f, 0.72f, 0f)) // still table
        plan.add(Vec3(1.5f, 0f, 0f)) // floor
        plan.add(Vec3(2.5f, 0f, 0f)) // floor

        val drops = plan.dominoDrops(spacing = 0.1f)

        // Everything up to the first floor spot is dropped from above the table.
        drops.filter { it.x < 1.45f }.forEach {
            assertEquals(0.72f + RunPlan.DROP_CLEARANCE, it.fromHeight, tolerance)
        }
        // On the last leg the drop height eases down to just above the floor, and never rises.
        val lastLeg = drops.filter { it.x > 1.55f }
        assertTrue(lastLeg.isNotEmpty())
        for (i in 1 until lastLeg.size) assertTrue(lastLeg[i].fromHeight <= lastLeg[i - 1].fromHeight + tolerance)
        assertEquals(RunPlan.DROP_CLEARANCE, drops.last().fromHeight, tolerance)
    }

    @Test
    fun aSharpCornerBetweenSpotsIsLaidOutAsABend() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.add(Vec3(1f, 0f, 0f))
        plan.add(Vec3(1f, 0f, 1f))

        val drops = plan.dominoDrops()

        var worst = 0f
        for (i in 1 until drops.size) {
            worst = maxOf(worst, kotlin.math.abs(drops[i].yawDegrees - drops[i - 1].yawDegrees))
        }
        assertTrue("neighbouring dominoes differ by $worst degrees", worst < 20f)
    }

    @Test
    fun aDrawnCurveIsOneStepToUndo() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        val curve = (1..30).map { Vec3(it * 0.03f, 0f, 0.3f * kotlin.math.sin(it * 0.1f)) }

        assertTrue(plan.addStroke(curve))
        assertEquals(2, plan.stepCount)
        assertTrue(plan.waypoints.size > 2)

        assertTrue(plan.undo())
        assertEquals(listOf(Vec3(0f, 0f, 0f)), plan.waypoints)
    }

    @Test
    fun aCurveStartingAtTheEndOfTheLineContinuesItWithoutAKink() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.add(Vec3(0.5f, 0f, 0f))
        // Starts 2 cm from the end of the line.
        val curve = listOf(Vec3(0.52f, 0f, 0.01f), Vec3(0.8f, 0f, 0.2f), Vec3(1f, 0f, 0.5f))

        assertTrue(plan.addStroke(curve))

        assertFalse(plan.waypoints.contains(Vec3(0.52f, 0f, 0.01f)))
        assertEquals(Vec3(1f, 0f, 0.5f), plan.waypoints.last())
    }

    @Test
    fun aCurveCanStartALine() {
        val plan = RunPlan()

        assertTrue(plan.addStroke(listOf(Vec3(0f, 0f, 0f), Vec3(0.2f, 0f, 0.1f), Vec3(0.4f, 0f, 0.4f))))

        assertTrue(plan.dominoDrops().isNotEmpty())
    }

    @Test
    fun aCurveTooShortToMatterIsRejected() {
        val plan = RunPlan()

        assertFalse(plan.addStroke(listOf(Vec3(0f, 0f, 0f), Vec3(0.01f, 0f, 0f))))
        assertTrue(plan.isEmpty)
    }

    @Test
    fun clearForgetsEverything() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.add(Vec3(1f, 0f, 0f))

        plan.clear()

        assertTrue(plan.isEmpty)
        assertTrue(plan.dominoDrops().isEmpty())
    }

    @Test
    fun theBellIsAStepOfItsOwnAndLeavesTheLineAlone() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.add(Vec3(1f, 0f, 0f))
        val before = plan.dominoDrops()

        plan.placeBell(Vec3(1.1f, 0f, 0f))

        assertEquals(Vec3(1.1f, 0f, 0f), plan.bell)
        assertEquals(3, plan.stepCount)
        assertEquals(before, plan.dominoDrops())
    }

    @Test
    fun placingTheBellAgainMovesItAndUndoPutsItBack() {
        val plan = RunPlan()
        plan.placeBell(Vec3(1f, 0f, 0f))
        plan.placeBell(Vec3(2f, 0f, 0f))
        assertEquals(Vec3(2f, 0f, 0f), plan.bell)

        plan.undo()
        assertEquals(Vec3(1f, 0f, 0f), plan.bell)

        plan.undo()
        assertEquals(null, plan.bell)
        assertTrue(plan.isEmpty)
    }

    @Test
    fun undoTakesBackWhicheverStepCameLast() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.placeBell(Vec3(1f, 0f, 0f))
        plan.add(Vec3(0.5f, 0f, 0f))

        plan.undo()

        assertEquals(1, plan.waypoints.size)
        assertEquals(Vec3(1f, 0f, 0f), plan.bell)
    }

    @Test
    fun clearRemovesTheBellToo() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.placeBell(Vec3(1f, 0f, 0f))

        plan.clear()

        assertEquals(null, plan.bell)
        assertTrue(plan.isEmpty)
    }

    @Test
    fun whatAChallengeSetCannotBeTakenBack() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.placeBell(Vec3(2f, 0f, 0f))
        plan.keepAsGiven()
        assertEquals(0, plan.stepCount)
        assertFalse(plan.undo())

        plan.add(Vec3(1f, 0f, 0f))
        plan.add(Vec3(1.5f, 0f, 0f))
        assertEquals(2, plan.stepCount)

        assertTrue(plan.undo())
        assertEquals(2, plan.waypoints.size)

        plan.clear()
        assertEquals(listOf(Vec3(0f, 0f, 0f)), plan.waypoints)
        assertEquals(Vec3(2f, 0f, 0f), plan.bell)
        assertEquals(0, plan.stepCount)
    }

    @Test
    fun clearingAllEndsTheChallengeToo() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0f, 0f))
        plan.placeBell(Vec3(2f, 0f, 0f))
        plan.keepAsGiven()
        plan.add(Vec3(1f, 0f, 0f))

        plan.clearAll()

        assertTrue(plan.isEmpty)
        assertEquals(null, plan.bell)
        plan.add(Vec3(0f, 0f, 0f))
        assertTrue("after a challenge has ended, steps can be taken back again", plan.undo())
    }
}
