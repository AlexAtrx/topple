package com.toppleroom.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectionsTest {
    /** Standing at the origin, eyes 1.6 m up, looking level along -Z. */
    private val player = Viewpoint(Vec3(0f, 1.6f, 0f), forward = Vec3(0f, 0f, -1f), right = Vec3(1f, 0f, 0f), up = Vec3(0f, 1f, 0f))

    @Test
    fun nothingIsSaidAboutWhatIsInView() {
        assertNull(Directions.toward(player, listOf(Vec3(0f, 1.4f, -2f), Vec3(0.5f, 1.3f, -2f))))
    }

    @Test
    fun somethingFarToOneSideIsToTheLeftOrRight() {
        assertEquals("Look to your left", Directions.toward(player, listOf(Vec3(-3f, 1.6f, -2f))))
        assertEquals("Look to your right", Directions.toward(player, listOf(Vec3(3f, 1.6f, -2f))))
    }

    @Test
    fun somethingOnTheFloorAtYourFeetIsDown() {
        assertEquals("Look down", Directions.toward(player, listOf(Vec3(0f, 0f, -1f))))
        assertEquals("Look down and to your left", Directions.toward(player, listOf(Vec3(-2f, 0f, -1f))))
    }

    @Test
    fun somethingBehindYouNeedsATurn() {
        assertEquals("Turn around", Directions.toward(player, listOf(Vec3(0f, 1f, 3f))))
        // Beside and a little behind is still to one side.
        assertEquals("Look to your right", Directions.toward(player, listOf(Vec3(3f, 1.6f, 0.5f))))
    }

    @Test
    fun onlyWhatIsOutOfViewDecidesTheWay() {
        val inView = Vec3(0f, 1.4f, -2f)
        val offToTheRight = Vec3(4f, 1.4f, -2f)

        assertEquals("Look to your right", Directions.toward(player, listOf(inView, offToTheRight)))
    }

    @Test
    fun whenLookingDownAtTheFloorTheFloorAheadIsInView() {
        val lookingDown =
            Viewpoint(Vec3(0f, 1.6f, 0f), forward = Vec3(0f, -0.68f, -0.733f), right = Vec3(1f, 0f, 0f), up = Vec3(0f, 0.733f, -0.68f))

        assertNull(Directions.toward(lookingDown, listOf(Vec3(-0.4f, 0f, -1.5f), Vec3(0.6f, 0f, -1.4f))))
    }
}
