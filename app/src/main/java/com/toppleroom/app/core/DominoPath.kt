package com.toppleroom.app.core

import kotlin.math.atan2

/** Physical size of one domino, in metres. Larger than a real one so it reads well in a headset. */
object DominoSpec {
    const val HEIGHT = 0.09f
    const val WIDTH = 0.045f
    const val THICKNESS = 0.014f

    /** Centre-to-centre gap. About 0.55 of the height topples reliably without looking crowded. */
    const val SPACING = 0.05f

    /** kg per cubic metre; roughly a dense plastic. */
    const val DENSITY = 900f
}

/**
 * Where one domino stands.
 *
 * @property base centre of the domino's footprint, on the supporting surface.
 * @property yawDegrees heading about +Y of the direction the domino falls toward.
 */
data class DominoPose(val base: Vec3, val yawDegrees: Float)

object DominoPath {
    /**
     * Turns a hand-drawn polyline into evenly spaced domino poses.
     *
     * The line is walked at a fixed horizontal [spacing]; each domino faces along the local
     * direction of travel, taken from its neighbours so that curves fan out smoothly.
     * Returns an empty list when the line is shorter than one spacing.
     */
    fun layOut(waypoints: List<Vec3>, spacing: Float = DominoSpec.SPACING): List<DominoPose> {
        require(spacing > 0f) { "spacing must be positive" }
        val points = resample(waypoints, spacing)
        if (points.size < 2) return emptyList()
        return points.mapIndexed { i, point ->
            val before = points[maxOf(i - 1, 0)]
            val after = points[minOf(i + 1, points.lastIndex)]
            DominoPose(point, headingDegrees(before, after))
        }
    }

    /** Points every [spacing] metres of horizontal travel along [waypoints], starting at the first. */
    fun resample(waypoints: List<Vec3>, spacing: Float): List<Vec3> {
        if (waypoints.isEmpty()) return emptyList()
        val out = ArrayList<Vec3>()
        out.add(waypoints.first())
        var carried = 0f // distance already travelled since the last emitted point
        for (i in 1 until waypoints.size) {
            val a = waypoints[i - 1]
            val b = waypoints[i]
            val segment = a.horizontalDistanceTo(b)
            if (segment < 1e-6f) continue
            var along = spacing - carried
            while (along <= segment + 1e-6f) {
                out.add(Vec3.lerp(a, b, (along / segment).coerceIn(0f, 1f)))
                along += spacing
            }
            carried = segment - (along - spacing)
        }
        return out
    }

    /**
     * Heading about +Y for a piece whose local +Z should point from [from] toward [to].
     * A yaw of 0 faces +Z; positive yaw turns toward +X.
     */
    fun headingDegrees(from: Vec3, to: Vec3): Float {
        val dx = to.x - from.x
        val dz = to.z - from.z
        if (dx * dx + dz * dz < 1e-12f) return 0f
        return Math.toDegrees(atan2(dx, dz).toDouble()).toFloat()
    }
}
