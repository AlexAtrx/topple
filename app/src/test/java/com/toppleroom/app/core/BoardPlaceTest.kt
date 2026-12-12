package com.toppleroom.app.core

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardPlaceTest {
    private val tolerance = 1e-3f

    /** Standing at (1, 1.6, 2), looking level along -Z. */
    private val player = Viewpoint(Vec3(1f, 1.6f, 2f), forward = Vec3(0f, 0f, -1f), right = Vec3(1f, 0f, 0f), up = Vec3(0f, 1f, 0f))

    @Test
    fun theBoardFloatsInFrontOfThePlayerBelowTheirEyes() {
        val board = BoardPlace.inFrontOf(player)

        assertEquals(1f, board.centre.x, tolerance)
        assertEquals(1.6f - BoardPlace.BELOW_EYES, board.centre.y, tolerance)
        assertEquals(2f - BoardPlace.AHEAD, board.centre.z, tolerance)
    }

    @Test
    fun itsLongSideRunsAcrossThePlayersView() {
        val corners = BoardPlace.inFrontOf(player).corners

        assertEquals(4, corners.size)
        corners.forEach { assertEquals(1.6f - BoardPlace.BELOW_EYES, it.y, tolerance) }
        assertEquals(BoardPlace.WIDTH, corners[0].horizontalDistanceTo(corners[1]), tolerance)
        assertEquals(BoardPlace.DEPTH, corners[1].horizontalDistanceTo(corners[2]), tolerance)
        assertEquals("across is along x here", 0f, corners[0].z - corners[1].z, tolerance)
        assertTrue("the near left corner is on the left", corners[0].x < corners[1].x)
        assertTrue("the near edge is nearer", corners[0].z > corners[3].z)
    }

    @Test
    fun lookingDownAtItTheWholeBoardIsInView() {
        val board = BoardPlace.inFrontOf(player)
        val forward = (board.centre - player.position).normalized()
        val right = Vec3(1f, 0f, 0f)
        val lookingAtIt = Viewpoint(player.position, forward, right, right.cross(forward))

        for (corner in board.corners) {
            val seen = lookingAtIt.sees(corner)
            assertNotNull(seen)
            assertTrue("$corner is at $seen", abs(seen!!.right) <= PanelPlacement.VIEW_EDGE_SIDEWAYS && abs(seen.up) <= PanelPlacement.VIEW_EDGE_UPWARD)
        }
    }

    @Test
    fun lookingStraightDownTheBoardStillGoesInFront() {
        val lookingDown = Viewpoint(Vec3(0f, 1.6f, 0f), forward = Vec3(0f, -0.99f, -0.14f), right = Vec3(1f, 0f, 0f), up = Vec3(0f, 0.14f, -0.99f))

        val board = BoardPlace.inFrontOf(lookingDown)

        assertEquals(-BoardPlace.AHEAD, board.centre.z, 0.01f)
    }

    @Test
    fun itsTopIsASurfaceToBuildOn() {
        val surface = BoardPlace.inFrontOf(player).surface()

        assertEquals(SurfaceKind.BOARD, surface.kind)
        assertEquals(BoardPlace.ID, surface.id)
        assertEquals(1.6f - BoardPlace.BELOW_EYES, surface.height, tolerance)
    }
}
