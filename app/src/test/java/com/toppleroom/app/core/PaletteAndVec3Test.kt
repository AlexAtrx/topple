package com.toppleroom.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteAndVec3Test {
    private val tolerance = 1e-4f

    @Test
    fun hsvMatchesThePrimaries() {
        assertEquals(Rgb(1f, 0f, 0f), Palette.hsv(0f, 1f, 1f))
        assertEquals(Rgb(0f, 1f, 0f), Palette.hsv(120f, 1f, 1f))
        assertEquals(Rgb(0f, 0f, 1f), Palette.hsv(240f, 1f, 1f))
    }

    @Test
    fun hueWrapsAround() {
        assertEquals(Palette.hsv(30f, 0.5f, 0.8f), Palette.hsv(390f, 0.5f, 0.8f))
        assertEquals(Palette.hsv(330f, 0.5f, 0.8f), Palette.hsv(-30f, 0.5f, 0.8f))
    }

    @Test
    fun runColoursStayInRangeAndDifferAlongTheRun() {
        val count = 40
        val colors = (0 until count).map { Palette.runColor(it, count) }

        colors.forEach { c ->
            assertTrue(c.r in 0f..1f && c.g in 0f..1f && c.b in 0f..1f)
        }
        assertNotEquals(colors.first(), colors.last())
        assertEquals(Palette.runColor(0, 1), Palette.runColor(0, 40)) // a single piece gets the first colour
    }

    @Test
    fun crossProductFollowsTheRightHandRule() {
        // Up crossed with forward gives the axis a domino spins about when it falls forward.
        assertEquals(Vec3(1f, 0f, 0f), Vec3.UP.cross(Vec3(0f, 0f, 1f)))
        assertEquals(Vec3(0f, 0f, -1f), Vec3.UP.cross(Vec3(1f, 0f, 0f)))
    }

    @Test
    fun normalizedHasUnitLengthAndZeroStaysZero() {
        assertEquals(1f, Vec3(3f, 4f, 12f).normalized().length, tolerance)
        assertEquals(Vec3.ZERO, Vec3.ZERO.normalized())
    }

    @Test
    fun horizontalDistanceIgnoresHeight() {
        assertEquals(5f, Vec3(0f, 0f, 0f).horizontalDistanceTo(Vec3(3f, 100f, 4f)), tolerance)
    }
}
