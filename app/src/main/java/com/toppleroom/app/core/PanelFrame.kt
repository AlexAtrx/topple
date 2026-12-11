package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * An upright rectangle floating in the room: the control panel.
 *
 * @property centre the middle of the panel, in metres.
 * @property yawDegrees which way its front faces: 0 faces +Z, 90 faces +X.
 * @property width its width in metres.
 * @property height its height in metres.
 */
data class PanelFrame(val centre: Vec3, val yawDegrees: Float, val width: Float, val height: Float) {

    /** The direction the front of the panel faces. */
    val facing: Vec3
        get() {
            val yaw = Math.toRadians(yawDegrees.toDouble())
            return Vec3(sin(yaw).toFloat(), 0f, cos(yaw).toFloat())
        }

    /** The direction from the panel's left edge to its right edge, as read from the front. */
    val across: Vec3
        get() {
            val yaw = Math.toRadians(yawDegrees.toDouble())
            return Vec3(cos(yaw).toFloat(), 0f, -sin(yaw).toFloat())
        }

    /**
     * A point on the panel. [u] runs from -1 at its left edge to 1 at its right edge, [v] from -1
     * at the bottom to 1 at the top.
     */
    fun pointAt(u: Float, v: Float): Vec3 =
        centre + across * (u * width / 2f) + Vec3.UP * (v * height / 2f)

    /**
     * How far from [from] the line of sight that passes through [through] goes on to cross the
     * panel, or null when it misses. A line passing within [margin] (a fraction of the panel's
     * size) of an edge counts as crossing.
     */
    fun crossingDistance(from: Vec3, through: Vec3, margin: Float = 0.1f): Float? {
        val direction = (through - from).normalized()
        val approach = direction.dot(facing)
        if (abs(approach) < 1e-4f) return null // looking along the panel, edge on
        val distance = (centre - from).dot(facing) / approach
        if (distance <= 0f) return null // the panel is behind
        val onPlane = from + direction * distance - centre
        val inside =
            abs(onPlane.dot(across)) <= width / 2f * (1f + margin) &&
                abs(onPlane.y) <= height / 2f * (1f + margin)
        return if (inside) distance else null
    }
}
