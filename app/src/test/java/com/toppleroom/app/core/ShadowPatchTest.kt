package com.toppleroom.app.core

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class ShadowPatchTest {
    private val halfRight = DominoSpec.WIDTH / 2f
    private val halfUp = DominoSpec.HEIGHT / 2f
    private val halfForward = DominoSpec.THICKNESS / 2f

    private val east = Vec3(1f, 0f, 0f)
    private val south = Vec3(0f, 0f, 1f)

    private fun domino(centre: Vec3, right: Vec3, up: Vec3, forward: Vec3, ground: Float = 0f) =
        ShadowPatch.under(centre, right, up, forward, halfRight, halfUp, halfForward, ground)

    @Test
    fun aStandingDominoShadowsItsOwnFootprint() {
        val patch = domino(Vec3(0.3f, halfUp, -1f), right = east, up = Vec3.UP, forward = south)

        assertEquals(0.3f, patch.centre.x, 1e-5f)
        assertEquals(0f, patch.centre.y, 1e-5f)
        assertEquals(-1f, patch.centre.z, 1e-5f)
        assertEquals(DominoSpec.WIDTH, patch.length, 1e-5f)
        assertEquals(DominoSpec.THICKNESS, patch.width, 1e-5f)
        assertEquals(1f, kotlin.math.abs(patch.lengthwise.x), 1e-5f)
        assertEquals(1f, patch.strength, 1e-5f)
    }

    @Test
    fun aDominoLyingFlatShadowsItsWholeFace() {
        // Fallen forward toward +Z: its top now points +Z and its front points down.
        val patch = domino(Vec3(0f, halfForward, halfUp), right = east, up = south, forward = Vec3(0f, -1f, 0f))

        assertEquals(DominoSpec.HEIGHT, patch.length, 1e-5f)
        assertEquals(DominoSpec.WIDTH, patch.width, 1e-5f)
        assertEquals(1f, kotlin.math.abs(patch.lengthwise.z), 1e-5f)
        assertEquals(halfUp, patch.centre.z, 1e-5f)
        assertEquals(1f, patch.strength, 1e-5f)
    }

    @Test
    fun aDominoHalfwayDownStretchesItsShadowTowardWhereItFalls() {
        // Tipped 45 degrees toward +Z about its front bottom edge, which stays at z = halfForward.
        val tilt = Math.toRadians(45.0)
        val up = Vec3(0f, cos(tilt).toFloat(), sin(tilt).toFloat())
        val forward = Vec3(0f, -sin(tilt).toFloat(), cos(tilt).toFloat())
        val pivot = Vec3(0f, 0f, halfForward)
        val centre = pivot + up * halfUp - forward * halfForward

        val patch = domino(centre, right = east, up = up, forward = forward)

        // Seen from above it covers from its back bottom edge to its top front edge.
        val back = pivot - forward * (2 * halfForward)
        val topFront = pivot + up * (2 * halfUp)
        assertEquals(topFront.z - back.z, patch.length, 1e-4f)
        assertEquals(DominoSpec.WIDTH, patch.width, 1e-5f)
        assertEquals((topFront.z + back.z) / 2f, patch.centre.z, 1e-4f)
        assertEquals(1f, patch.strength, 1e-5f)
    }

    @Test
    fun aTurnedDominoTurnsItsShadow() {
        val yaw = Math.toRadians(30.0)
        val right = Vec3(cos(yaw).toFloat(), 0f, -sin(yaw).toFloat())
        val forward = Vec3(sin(yaw).toFloat(), 0f, cos(yaw).toFloat())

        val patch = domino(Vec3(0f, halfUp, 0f), right = right, up = Vec3.UP, forward = forward)

        assertEquals(1f, kotlin.math.abs(patch.lengthwise.dot(right)), 1e-5f)
        assertEquals(DominoSpec.WIDTH, patch.length, 1e-5f)
        assertEquals(DominoSpec.THICKNESS, patch.width, 1e-5f)
    }

    @Test
    fun aDominoLiftedOffTheGroundCastsAFainterShadowAndNoneFromHighUp() {
        val halfway = domino(Vec3(0f, 0.4f + halfUp + ShadowPatch.FADE_HEIGHT / 2f, 0f), east, Vec3.UP, south, ground = 0.4f)
        val high = domino(Vec3(0f, 0.4f + halfUp + ShadowPatch.FADE_HEIGHT * 2f, 0f), east, Vec3.UP, south, ground = 0.4f)

        assertEquals(0.5f, halfway.strength, 1e-4f)
        assertEquals(0.4f, halfway.centre.y, 1e-5f)
        assertEquals(0f, high.strength, 1e-5f)
    }
}
