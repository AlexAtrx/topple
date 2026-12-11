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
    fun eachLegUsesItsOwnHeight() {
        val plan = RunPlan()
        plan.add(Vec3(0f, 0.72f, 0f)) // table
        plan.add(Vec3(0.5f, 0.72f, 0f)) // still table
        plan.add(Vec3(1.5f, 0f, 0f)) // floor
        plan.add(Vec3(2.5f, 0f, 0f)) // floor

        val drops = plan.dominoDrops(spacing = 0.1f)

        val onLastLeg = drops.filter { it.x > 1.55f }
        assertTrue(onLastLeg.isNotEmpty())
        onLastLeg.forEach { assertEquals(RunPlan.DROP_CLEARANCE, it.fromHeight, tolerance) }
        val onFirstLeg = drops.filter { it.x < 0.45f }
        onFirstLeg.forEach { assertEquals(0.72f + RunPlan.DROP_CLEARANCE, it.fromHeight, tolerance) }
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
}
