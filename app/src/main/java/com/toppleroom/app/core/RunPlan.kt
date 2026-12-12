package com.toppleroom.app.core

/**
 * What the player has built so far, as a list of steps in the order they were made.
 *
 * A step is a stroke of the domino line (a single picked spot, or a curve drawn by pinching and
 * dragging) or the placing of the bell. All strokes are joined end to end into one line, corners
 * are rounded, and dominoes are laid along the result. Undo takes back one step at a time.
 */
class RunPlan {
    private sealed interface Step

    private data class Stroke(val points: List<Vec3>) : Step

    private data class Bell(val at: Vec3) : Step

    private val steps = ArrayList<Step>()

    /** How many steps at the start were set by a challenge. The player cannot take those back. */
    private var given = 0

    /** Every point of every stroke, in order. Each one lies on a real surface. */
    val waypoints: List<Vec3>
        get() = steps.filterIsInstance<Stroke>().flatMap { it.points }

    /**
     * Where the bell stands, or null when the player has not placed one. Placing it again moves
     * it, and undoing that puts it back where it stood before.
     */
    val bell: Vec3?
        get() = steps.filterIsInstance<Bell>().lastOrNull()?.at

    val isEmpty: Boolean
        get() = steps.isEmpty()

    /** How many steps the player can still undo: their own, not the ones a challenge set. */
    val stepCount: Int
        get() = steps.size - given

    /**
     * Adds a single spot. A spot that almost coincides with the end of the line is ignored,
     * because a double pinch should not create a zero-length leg.
     *
     * @return true when the spot was added.
     */
    fun add(point: Vec3): Boolean {
        val last = waypoints.lastOrNull()
        if (last != null && last.horizontalDistanceTo(point) < MIN_LEG) return false
        steps.add(Stroke(listOf(point)))
        return true
    }

    /**
     * Adds a drawn curve as one undoable step. The curve is thinned first, so the line keeps
     * its shape without following every tremor of the hand. When the curve starts where the
     * line currently ends, it simply continues the line.
     *
     * @return true when the curve was long enough to keep.
     */
    fun addStroke(points: List<Vec3>): Boolean {
        var shaped = PathShaper.simplify(points)
        val last = waypoints.lastOrNull()
        if (last != null && shaped.isNotEmpty() && last.horizontalDistanceTo(shaped.first()) < JOIN_DISTANCE) {
            shaped = shaped.drop(1)
        }
        val start = last ?: shaped.firstOrNull() ?: return false
        if (PathShaper.length(listOf(start) + shaped) < MIN_LEG) return false
        if (shaped.isEmpty()) return false
        steps.add(Stroke(shaped))
        return true
    }

    /** Stands the bell at [at], moving it there if it already stands somewhere. */
    fun placeBell(at: Vec3) {
        steps.add(Bell(at))
    }

    /**
     * Makes everything placed so far part of a challenge: its start and its bell. From here on
     * [undo] and [clear] only take back what the player adds.
     */
    fun keepAsGiven() {
        given = steps.size
    }

    /** Takes back the player's most recent step. @return true when there was one to take back. */
    fun undo(): Boolean {
        if (steps.size <= given) return false
        steps.removeAt(steps.lastIndex)
        return true
    }

    /** Takes back everything the player added. What a challenge set stays. */
    fun clear() {
        while (steps.size > given) steps.removeAt(steps.lastIndex)
    }

    /** Empties the plan altogether, a challenge's own steps included. */
    fun clearAll() {
        steps.clear()
        given = 0
    }

    /**
     * Where dominoes should stand, with the height each one should be dropped from.
     *
     * A leg can step between surfaces of different heights (table to floor). Dropping every
     * domino of that leg from just above the higher end keeps the first part on the table and
     * lets the rest land on the floor, instead of burying dominoes under the table.
     */
    fun dominoDrops(spacing: Float = DominoSpec.SPACING): List<DominoDrop> {
        val points = waypoints
        if (points.size < 2) return emptyList()
        // Carry the drop height in y, so rounding and resampling blend it along with the shape.
        val withDropHeights =
            points.mapIndexed { i, p ->
                val before = points[maxOf(i - 1, 0)]
                val after = points[minOf(i + 1, points.lastIndex)]
                Vec3(p.x, maxOf(before.y, p.y, after.y) + DROP_CLEARANCE, p.z)
            }
        return DominoPath.layOut(PathShaper.roundCorners(withDropHeights), spacing).map { pose ->
            DominoDrop(
                x = pose.base.x,
                z = pose.base.z,
                fromHeight = pose.base.y,
                yawDegrees = pose.yawDegrees,
            )
        }
    }

    companion object {
        /** Shortest leg worth keeping, in metres. */
        const val MIN_LEG = 0.03f

        /** A curve that starts this close to the end of the line continues it without a kink. */
        const val JOIN_DISTANCE = 0.08f

        /** How far above the higher end of a leg the downward probe starts. */
        const val DROP_CLEARANCE = 0.12f
    }
}

/** One domino to place: drop straight down at ([x], [z]) starting from [fromHeight]. */
data class DominoDrop(val x: Float, val z: Float, val fromHeight: Float, val yawDegrees: Float)
