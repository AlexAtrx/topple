package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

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
     * True when two dominoes standing at [a] and [b] would touch or overlap, leaving less than
     * [margin] metres between their footprints. Where a line crosses itself this is what keeps
     * a domino from being stood inside another, which would shove both over before the run.
     * Dominoes on different levels (a table and the floor under it) never overlap.
     */
    fun footprintsOverlap(a: DominoPose, b: DominoPose, margin: Float = FOOTPRINT_MARGIN): Boolean {
        if (abs(a.base.y - b.base.y) > DominoSpec.HEIGHT) return false
        val dx = b.base.x - a.base.x
        val dz = b.base.z - a.base.z
        if (dx * dx + dz * dz > FAR_APART * FAR_APART) return false
        // Two rectangles are apart exactly when, seen along one of their edges, there is a gap.
        val along = DominoSpec.THICKNESS / 2f + margin / 2f
        val across = DominoSpec.WIDTH / 2f + margin / 2f
        val axes = floatArrayOf(a.yawDegrees, a.yawDegrees + 90f, b.yawDegrees, b.yawDegrees + 90f)
        for (degrees in axes) {
            val angle = Math.toRadians(degrees.toDouble())
            val ax = sin(angle).toFloat()
            val az = cos(angle).toFloat()
            val reach = reachAlong(a.yawDegrees, ax, az, along, across) + reachAlong(b.yawDegrees, ax, az, along, across)
            if (abs(dx * ax + dz * az) > reach) return false
        }
        return true
    }

    /**
     * True when the footprint of a domino standing at [pose] comes within [radius] metres of
     * [centre] (heights ignored): the domino would stand on or against a round thing there.
     */
    fun footprintTouchesCircle(pose: DominoPose, centre: Vec3, radius: Float): Boolean {
        val yaw = Math.toRadians(pose.yawDegrees.toDouble())
        val forwardX = sin(yaw).toFloat()
        val forwardZ = cos(yaw).toFloat()
        val dx = centre.x - pose.base.x
        val dz = centre.z - pose.base.z
        // The circle's centre as the domino sees it, and the nearest point of the footprint to it.
        val ahead = dx * forwardX + dz * forwardZ
        val aside = dx * forwardZ - dz * forwardX
        val nearestAhead = ahead.coerceIn(-DominoSpec.THICKNESS / 2f, DominoSpec.THICKNESS / 2f)
        val nearestAside = aside.coerceIn(-DominoSpec.WIDTH / 2f, DominoSpec.WIDTH / 2f)
        val gapAhead = ahead - nearestAhead
        val gapAside = aside - nearestAside
        return gapAhead * gapAhead + gapAside * gapAside <= radius * radius
    }

    /**
     * True when a domino standing at [pose], falling the way it faces, would strike a round thing
     * of [radius] metres centred at [centre] on the same ground: the thing is ahead of it, close
     * enough for the falling top to reach, and not so far to one side that the domino falls past.
     */
    fun strikes(pose: DominoPose, centre: Vec3, radius: Float): Boolean {
        if (abs(pose.base.y - centre.y) >= DominoSpec.HEIGHT / 2f) return false
        val yaw = Math.toRadians(pose.yawDegrees.toDouble())
        val forwardX = sin(yaw).toFloat()
        val forwardZ = cos(yaw).toFloat()
        val dx = centre.x - pose.base.x
        val dz = centre.z - pose.base.z
        val ahead = dx * forwardX + dz * forwardZ
        val aside = abs(dx * forwardZ - dz * forwardX)
        return ahead > 0f &&
            ahead <= DominoSpec.HEIGHT + radius - STRIKE_MARGIN &&
            aside <= DominoSpec.WIDTH / 2f + radius - STRIKE_MARGIN
    }

    /** How far inside the exact reach a strike has to be, so that a near miss is not counted, in metres. */
    private const val STRIKE_MARGIN = 0.005f

    /** How far a footprint facing [yawDegrees] extends from its centre in the direction ([ax], [az]). */
    private fun reachAlong(yawDegrees: Float, ax: Float, az: Float, along: Float, across: Float): Float {
        val yaw = Math.toRadians(yawDegrees.toDouble())
        val forwardX = sin(yaw).toFloat()
        val forwardZ = cos(yaw).toFloat()
        return along * abs(forwardX * ax + forwardZ * az) + across * abs(forwardZ * ax - forwardX * az)
    }

    /** Free space wanted between two footprints, in metres. */
    const val FOOTPRINT_MARGIN = 0.004f

    /** Dominoes whose centres are farther apart than this, in metres, cannot touch. */
    private const val FAR_APART = 0.07f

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
