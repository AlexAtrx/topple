package com.toppleroom.app.core

import kotlin.math.sqrt

/**
 * Minimal 3D vector for game logic.
 *
 * Everything in the `core` package is plain Kotlin with no PICO SDK types, so it runs in ordinary
 * JVM unit tests. Coordinates follow the stage: metres, origin on the floor, +Y up, -Z forward.
 */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Float) = Vec3(x * scale, y * scale, z * scale)

    val length: Float
        get() = sqrt(x * x + y * y + z * z)

    /** Distance ignoring height, which is what matters when spacing pieces along a surface. */
    fun horizontalDistanceTo(other: Vec3): Float {
        val dx = x - other.x
        val dz = z - other.z
        return sqrt(dx * dx + dz * dz)
    }

    fun normalized(): Vec3 {
        val l = length
        return if (l < 1e-6f) ZERO else this * (1f / l)
    }

    fun dot(other: Vec3) = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3) =
        Vec3(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)

        fun lerp(a: Vec3, b: Vec3, t: Float) = a + (b - a) * t
    }
}
