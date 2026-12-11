package com.toppleroom.app.core

import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Turns what the player drew into a line dominoes can actually follow.
 *
 * All geometry here is done in the horizontal plane (x and z). The y of each point is carried
 * along and blended, so callers may store a height or any other per-point value in it.
 */
object PathShaper {
    /**
     * A falling domino only knocks the next one over if the two face nearly the same way. With
     * the default spacing, this radius turns the line by about 13 degrees per domino.
     */
    const val CORNER_RADIUS = 0.22f

    /** Turns gentler than this are left alone, in radians (about 10 degrees). */
    private const val MIN_TURN = 0.175f

    /** Spacing of the points generated along a rounded corner, in metres. */
    private const val ARC_STEP = 0.025f

    /**
     * Replaces every sharp corner of [points] with an arc of [radius], so a line through a few
     * picked spots bends instead of kinking. Where the legs next to a corner are too short for
     * the full radius, a tighter arc that fits is used. The first and last points are kept.
     */
    fun roundCorners(points: List<Vec3>, radius: Float = CORNER_RADIUS): List<Vec3> {
        if (points.size < 3 || radius <= 0f) return points
        val out = ArrayList<Vec3>(points.size * 4)
        out.add(points.first())
        for (i in 1 until points.lastIndex) {
            val from = out.last()
            val corner = points[i]
            val to = points[i + 1]
            val lengthIn = from.horizontalDistanceTo(corner)
            val lengthOut = corner.horizontalDistanceTo(to)
            if (lengthIn < 1e-4f || lengthOut < 1e-4f) continue
            val inX = (corner.x - from.x) / lengthIn
            val inZ = (corner.z - from.z) / lengthIn
            val outX = (to.x - corner.x) / lengthOut
            val outZ = (to.z - corner.z) / lengthOut
            val turn = acos((inX * outX + inZ * outZ).coerceIn(-1f, 1f))
            if (turn < MIN_TURN) {
                out.add(corner)
                continue
            }
            // Distance from the corner to where the arc touches each leg. The leg after this
            // corner keeps half its length free for the next corner, unless it is the last leg.
            val roomOut = if (i + 1 == points.lastIndex) lengthOut else lengthOut * 0.5f
            val halfTan = tan(turn / 2f)
            val tangent = min(radius * halfTan, min(lengthIn, roomOut))
            val arcRadius = tangent / halfTan
            val startX = corner.x - inX * tangent
            val startZ = corner.z - inZ * tangent
            val startY = lerp(corner.y, from.y, tangent / lengthIn)
            val endY = lerp(corner.y, to.y, tangent / lengthOut)
            // The centre lies to the side the line turns toward.
            val side = if (inX * outZ - inZ * outX > 0f) 1f else -1f
            val centreX = startX - inZ * side * arcRadius
            val centreZ = startZ + inX * side * arcRadius
            val steps = maxOf(2, ceil(arcRadius * turn / ARC_STEP).toInt())
            val spokeX = startX - centreX
            val spokeZ = startZ - centreZ
            for (k in 0..steps) {
                val t = k.toFloat() / steps
                val angle = turn * t * side
                val c = cos(angle)
                val s = sin(angle)
                out.add(
                    Vec3(
                        centreX + spokeX * c - spokeZ * s,
                        lerp(startY, endY, t),
                        centreZ + spokeX * s + spokeZ * c,
                    )
                )
            }
        }
        val cleaned = dropRepeats(out)
        // When the last bend runs right up to the end of the line, finish on the exact point the
        // player picked instead of the arc's rounded-off copy of it.
        val end = points.last()
        if (cleaned.last().horizontalDistanceTo(end) <= 1e-4f) cleaned[cleaned.lastIndex] = end
        else cleaned.add(end)
        return cleaned
    }

    /**
     * Thins a hand-drawn stroke: points that lie within [tolerance] metres of the straight line
     * between their kept neighbours are dropped (Ramer-Douglas-Peucker). Removes hand jitter and
     * keeps the shape.
     */
    fun simplify(points: List<Vec3>, tolerance: Float = 0.012f): List<Vec3> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        val pending = ArrayDeque<IntRange>()
        pending.add(0..points.lastIndex)
        while (pending.isNotEmpty()) {
            val range = pending.removeLast()
            var worst = -1
            var worstDistance = tolerance
            for (i in range.first + 1 until range.last) {
                val d = distanceToSegment(points[i], points[range.first], points[range.last])
                if (d > worstDistance) {
                    worstDistance = d
                    worst = i
                }
            }
            if (worst >= 0) {
                keep[worst] = true
                pending.add(range.first..worst)
                pending.add(worst..range.last)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    /** Total horizontal length of a line through [points]. */
    fun length(points: List<Vec3>): Float {
        var total = 0f
        for (i in 1 until points.size) total += points[i - 1].horizontalDistanceTo(points[i])
        return total
    }

    private fun distanceToSegment(p: Vec3, a: Vec3, b: Vec3): Float {
        val abX = b.x - a.x
        val abZ = b.z - a.z
        val lengthSquared = abX * abX + abZ * abZ
        if (lengthSquared < 1e-12f) return p.horizontalDistanceTo(a)
        val t = (((p.x - a.x) * abX + (p.z - a.z) * abZ) / lengthSquared).coerceIn(0f, 1f)
        val dx = p.x - (a.x + abX * t)
        val dz = p.z - (a.z + abZ * t)
        return sqrt(dx * dx + dz * dz)
    }

    private fun dropRepeats(points: List<Vec3>): ArrayList<Vec3> {
        val out = ArrayList<Vec3>(points.size)
        for (p in points) {
            if (out.isEmpty() || out.last().horizontalDistanceTo(p) > 1e-4f) out.add(p)
        }
        return out
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t.coerceIn(0f, 1f)
}
