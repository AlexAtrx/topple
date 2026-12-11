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

/** A pose together with the index of the leg of the drawn line it sits on. */
data class PlacedOnLeg(val pose: DominoPose, val leg: Int)

object DominoPath {
    /**
     * Turns a hand-drawn polyline into evenly spaced domino poses.
     *
     * The line is walked at a fixed horizontal [spacing]; each domino faces along the local
     * direction of travel, taken from its neighbours so that curves fan out smoothly.
     * Returns an empty list when the line is shorter than one spacing.
     */
    fun layOut(waypoints: List<Vec3>, spacing: Float = DominoSpec.SPACING): List<DominoPose> =
        layOutWithLegs(waypoints, spacing).map { it.pose }

    /**
     * Like [layOut], but each pose also says which leg of the line it came from (leg `i` runs
     * from waypoint `i` to waypoint `i + 1`). Callers use the leg to decide which surface a
     * domino belongs on when a line steps from one height to another.
     */
    fun layOutWithLegs(
        waypoints: List<Vec3>,
        spacing: Float = DominoSpec.SPACING,
    ): List<PlacedOnLeg> {
        require(spacing > 0f) { "spacing must be positive" }
        val samples = resampleWithLegs(waypoints, spacing)
        if (samples.size < 2) return emptyList()
        return samples.mapIndexed { i, sample ->
            val before = samples[maxOf(i - 1, 0)].point
            val after = samples[minOf(i + 1, samples.lastIndex)].point
            PlacedOnLeg(DominoPose(sample.point, headingDegrees(before, after)), sample.leg)
        }
    }

    /** Points every [spacing] metres of horizontal travel along [waypoints], starting at the first. */
    fun resample(waypoints: List<Vec3>, spacing: Float): List<Vec3> =
        resampleWithLegs(waypoints, spacing).map { it.point }

    private class Sample(val point: Vec3, val leg: Int)

    private fun resampleWithLegs(waypoints: List<Vec3>, spacing: Float): List<Sample> {
        if (waypoints.isEmpty()) return emptyList()
        val out = ArrayList<Sample>()
        out.add(Sample(waypoints.first(), 0))
        var carried = 0f // distance already travelled since the last emitted point
        for (i in 1 until waypoints.size) {
            val a = waypoints[i - 1]
            val b = waypoints[i]
            val segment = a.horizontalDistanceTo(b)
            if (segment < 1e-6f) continue
            var along = spacing - carried
            while (along <= segment + 1e-6f) {
                out.add(Sample(Vec3.lerp(a, b, (along / segment).coerceIn(0f, 1f)), i - 1))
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
