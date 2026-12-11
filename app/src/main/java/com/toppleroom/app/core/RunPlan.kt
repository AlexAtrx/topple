package com.toppleroom.app.core

/**
 * What the player has drawn so far: the spots they picked on real surfaces, in order.
 * Dominoes are laid along the straight legs between consecutive spots.
 */
class RunPlan {
    private val points = ArrayList<Vec3>()

    val waypoints: List<Vec3>
        get() = points

    val isEmpty: Boolean
        get() = points.isEmpty()

    /**
     * Adds a spot. A spot that almost coincides with the previous one is ignored, because a
     * double pinch should not create a zero-length leg.
     *
     * @return true when the spot was added.
     */
    fun add(point: Vec3): Boolean {
        val last = points.lastOrNull()
        if (last != null && last.horizontalDistanceTo(point) < MIN_LEG) return false
        points.add(point)
        return true
    }

    /** Removes the most recent spot. @return true when there was one to remove. */
    fun undo(): Boolean {
        if (points.isEmpty()) return false
        points.removeAt(points.lastIndex)
        return true
    }

    fun clear() {
        points.clear()
    }

    /**
     * Where dominoes should stand, with the height each one should be dropped from.
     *
     * A leg can step between surfaces of different heights (table to floor). Dropping every
     * domino of that leg from just above the higher end keeps the first part on the table and
     * lets the rest land on the floor, instead of burying dominoes under the table.
     */
    fun dominoDrops(spacing: Float = DominoSpec.SPACING): List<DominoDrop> =
        DominoPath.layOutWithLegs(points, spacing).map { placed ->
            val a = points[placed.leg]
            val b = points[minOf(placed.leg + 1, points.lastIndex)]
            DominoDrop(
                x = placed.pose.base.x,
                z = placed.pose.base.z,
                fromHeight = maxOf(a.y, b.y) + DROP_CLEARANCE,
                yawDegrees = placed.pose.yawDegrees,
            )
        }

    companion object {
        /** Shortest leg worth keeping, in metres. */
        const val MIN_LEG = 0.03f

        /** How far above the higher end of a leg the downward probe starts. */
        const val DROP_CLEARANCE = 0.12f
    }
}

/** One domino to place: drop straight down at ([x], [z]) starting from [fromHeight]. */
data class DominoDrop(val x: Float, val z: Float, val fromHeight: Float, val yawDegrees: Float)
