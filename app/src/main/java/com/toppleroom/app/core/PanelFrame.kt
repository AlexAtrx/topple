package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A flat rectangle floating in the room: the control panel.
 *
 * @property centre the middle of the panel, in metres.
 * @property across the direction from its left edge to its right edge, as read from the front.
 * @property upward the direction from its bottom edge to its top edge.
 * @property width its width in metres.
 * @property height its height in metres.
 */
data class PanelFrame(
    val centre: Vec3,
    val across: Vec3,
    val upward: Vec3,
    val width: Float,
    val height: Float,
) {
    /** The direction the front of the panel faces. */
    val facing: Vec3
        get() = across.cross(upward)

    /**
     * A point on the panel. [u] runs from -1 at its left edge to 1 at its right edge, [v] from -1
     * at the bottom to 1 at the top.
     */
    fun pointAt(u: Float, v: Float): Vec3 =
        centre + across * (u * width / 2f) + upward * (v * height / 2f)

    /**
     * Where the line of sight that starts at [from] and passes through [through] goes on to meet
     * the panel, or null when it misses. A line passing within [margin] (a fraction of the
     * panel's size) of an edge counts as meeting it.
     */
    fun crossing(from: Vec3, through: Vec3, margin: Float = 0.1f): Crossing? {
        val direction = (through - from).normalized()
        val approach = direction.dot(facing)
        if (abs(approach) < 1e-4f) return null // looking along the panel, edge on
        val distance = (centre - from).dot(facing) / approach
        if (distance <= 0f) return null // the panel is behind
        val onPlane = from + direction * distance - centre
        val u = onPlane.dot(across) / (width / 2f)
        val v = onPlane.dot(upward) / (height / 2f)
        return if (abs(u) <= 1f + margin && abs(v) <= 1f + margin) Crossing(u, v, distance) else null
    }

    companion object {
        /** A panel standing upright, its front turned to face [yawDegrees]: 0 faces +Z, 90 faces +X. */
        fun upright(centre: Vec3, yawDegrees: Float, width: Float, height: Float): PanelFrame {
            val yaw = Math.toRadians(yawDegrees.toDouble())
            return PanelFrame(centre, Vec3(cos(yaw).toFloat(), 0f, -sin(yaw).toFloat()), Vec3.UP, width, height)
        }
    }
}

/**
 * Where a line of sight meets the panel: [u] and [v] as in [PanelFrame.pointAt], and how far from
 * the eye, in metres.
 */
data class Crossing(val u: Float, val v: Float, val distance: Float)
