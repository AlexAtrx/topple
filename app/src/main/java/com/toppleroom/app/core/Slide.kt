package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One box of a chute, in the room: [width] across the chute, [thickness] up from its running
 * surface, [length] along it. It is turned [yawDegrees] about the upright (the way of a domino
 * facing the same way) and then tipped [pitchDegrees] nose down.
 */
data class Plank(
    val centre: Vec3,
    val width: Float,
    val thickness: Float,
    val length: Float,
    val pitchDegrees: Float,
    val yawDegrees: Float,
)

/**
 * A chute that takes the run down from the edge of a piece of furniture to the floor below it,
 * and the ball that rolls down it.
 *
 * Where a line of dominoes drops off furniture further than a falling domino can be trusted to
 * carry on, the run goes on by ball: the last domino on top (the pusher) knocks a ball waiting
 * on a short level landing at the edge, the ball rolls down a straight slope that curves out
 * onto the floor, rolls off the end and knocks the first domino down there (the catcher).
 *
 * Places along the chute are measured from [edge], the point of the furniture's edge where the
 * line leaves it, along [heading], a level unit vector: negative behind the edge, on top.
 *
 * @property top the height of the furniture's top; [bottom] the height of the floor below.
 */
data class Slide(val edge: Vec3, val heading: Vec3, val top: Float, val bottom: Float) {
    /** The running surface the ball rolls on, from the back of the landing to the end of the run-out: (along, height) pairs. */
    val profile: List<Pair<Float, Float>>

    /** Where along the chute its parts begin and end. */
    val landingStart = -LANDING
    val slopeEnd: Float
    val curveEnd: Float
    val runOutEnd: Float

    init {
        val high = top + PLANK
        val low = bottom + PLANK
        val angle = Math.toRadians(SLOPE_DEGREES.toDouble())
        val curveDrop = (ARC_RADIUS * (1 - cos(angle))).toFloat()
        val curveRun = (ARC_RADIUS * sin(angle)).toFloat()
        slopeEnd = ((high - (low + curveDrop)) / tan(angle)).toFloat()
        curveEnd = slopeEnd + curveRun
        runOutEnd = curveEnd + RUN_OUT
        val points = arrayListOf(landingStart to high, 0f to high, slopeEnd to low + curveDrop)
        for (k in 1..CURVE_STEPS) {
            // Round the bottom off along a circle that leaves the slope at its angle and meets the floor level.
            val a = angle * (1.0 - k.toDouble() / CURVE_STEPS)
            points.add((curveEnd - ARC_RADIUS * sin(a)).toFloat() to (low + ARC_RADIUS * (1 - cos(a))).toFloat())
        }
        points.add(runOutEnd to low)
        profile = points
    }

    /** The height of the running surface [along] metres down the chute. */
    fun surfaceAt(along: Float): Float {
        if (along <= profile.first().first) return profile.first().second
        for ((a, b) in profile.zipWithNext()) {
            if (along <= b.first) return a.second + (b.second - a.second) * (along - a.first) / (b.first - a.first)
        }
        return profile.last().second
    }

    /** The point [along] metres down the chute at [height]. */
    fun at(along: Float, height: Float): Vec3 = Vec3(edge.x + heading.x * along, height, edge.z + heading.z * along)

    /** Which way the chute runs, as a domino's yaw. */
    val yawDegrees: Float
        get() = DominoPath.headingDegrees(Vec3.ZERO, heading)

    /** Where the ball waits: on the landing, just short of the slope. */
    val ball: Vec3
        get() = at(-(BALL_RADIUS + BALL_SHORT_OF_EDGE), top + PLANK + BALL_RADIUS)

    /** Where along the chute the pusher stands: on the furniture, just behind the landing. */
    val pusherAlong: Float
        get() = landingStart - PUSHER_GAP - DominoSpec.THICKNESS / 2f

    /** Where along the chute the catcher stands: on the floor, a little after the run-out. */
    val catcherAlong: Float
        get() = runOutEnd + CATCHER_GAP + DominoSpec.THICKNESS / 2f

    /** The domino that knocks the ball. */
    val pusher: DominoDrop
        get() = at(pusherAlong, top).let { DominoDrop(it.x, it.z, top + RunPlan.DROP_CLEARANCE, yawDegrees) }

    /** The first domino the ball knocks on the floor. */
    val catcher: DominoDrop
        get() = at(catcherAlong, bottom).let { DominoDrop(it.x, it.z, bottom + RunPlan.DROP_CLEARANCE, yawDegrees) }

    /** The boxes of the chute: for every stretch of the running surface a board, and a rail on either side of it. */
    val planks: List<Plank>
        get() {
            val boards = ArrayList<Plank>()
            val across = Vec3(-heading.z, 0f, heading.x)
            for (i in 0 until profile.size - 1) {
                // Boards overlap where the chute bends up, out of the ball's way under the next
                // one; where it bends down, at the edge, they only meet.
                val (startOverlap, endOverlap) =
                    when (i) {
                        0 -> 0f to 0f
                        1 -> 0f to OVERLAP
                        profile.size - 2 -> OVERLAP to 0f
                        else -> OVERLAP to OVERLAP
                    }
                val (s0, y0) = profile[i]
                val (s1, y1) = profile[i + 1]
                val run = s1 - s0
                val rise = y1 - y0
                val length = sqrt(run * run + rise * rise)
                val ts = run / length
                val ty = rise / length
                // Up from the running surface, tipped forward where it slopes.
                val ns = -ty
                val ny = ts
                val midAlong = (s0 + s1) / 2f + ts * (endOverlap - startOverlap) / 2f
                val midHeight = (y0 + y1) / 2f + ty * (endOverlap - startOverlap) / 2f
                val pitch = Math.toDegrees(atan2(-rise, run).toDouble()).toFloat()
                val full = length + startOverlap + endOverlap
                boards.add(
                    Plank(at(midAlong - ns * PLANK / 2f, midHeight - ny * PLANK / 2f), WIDTH, PLANK, full, pitch, yawDegrees)
                )
                // Each rail stands on the board's edge, from its underside up past the running surface.
                val railUp = (RAIL_HEIGHT - PLANK) / 2f
                for (side in SIDES) {
                    val centre = at(midAlong + ns * railUp, midHeight + ny * railUp) + across * (side * (INNER / 2f + RAIL / 2f))
                    boards.add(Plank(centre, RAIL, PLANK + RAIL_HEIGHT, full, pitch, yawDegrees))
                }
            }
            return boards
        }

    companion object {
        /** A drop off furniture bigger than this, in metres, is taken by a chute; a smaller one by falling dominoes. */
        const val FROM = 0.25f

        /** A drop bigger than this, in metres, gets no chute: it would run too far across the floor. */
        const val MOST = 0.95f

        const val BALL_RADIUS = 0.045f

        /** How steeply the chute runs down, and the radius of its curve onto the floor. */
        const val SLOPE_DEGREES = 35f
        const val ARC_RADIUS = 0.3f
        const val CURVE_STEPS = 4

        /** The boards' thickness, the gap the ball runs in, and the rails beside it. */
        const val PLANK = 0.012f
        const val INNER = 2 * BALL_RADIUS + 0.02f
        const val RAIL = 0.01f
        const val RAIL_HEIGHT = 0.035f
        const val WIDTH = INNER + 2 * RAIL

        /** The level landing the ball waits on, behind the edge, and the flat stretch on the floor at the bottom. */
        const val LANDING = 2 * BALL_RADIUS + 0.02f
        const val RUN_OUT = 0.12f

        /** The ball waits this far short of the edge, in metres. */
        const val BALL_SHORT_OF_EDGE = 0.01f

        /** Between the pusher's face and the landing, and between the run-out's end and the catcher, in metres. */
        const val PUSHER_GAP = 0.008f
        const val CATCHER_GAP = 0.05f

        /** How much boards overlap where the chute bends up. */
        const val OVERLAP = 0.006f

        private val SIDES = floatArrayOf(-1f, 1f)
    }
}

/**
 * Where a line drops off furniture by more than a falling domino can be trusted with, puts a
 * [Slide] there: the dominoes the chute and its ball take the place of are left out, and the
 * pusher and the catcher are put in.
 */
object Slides {
    /** Why a drop off furniture got no chute. */
    enum class Why { TOO_HIGH, NO_ROOM }

    /** A drop that got no chute: [why] for the player, [detail] for the log. */
    data class Refused(val why: Why, val detail: String)

    /**
     * The dominoes to stand, in order along the line, and the chutes between them. [refused]
     * says why each drop off furniture that got no chute got none.
     */
    data class Planned(val drops: List<DominoDrop>, val slides: List<Slide>, val refused: List<Refused> = emptyList())

    /**
     * @param drops where the line's dominoes would go without chutes.
     * @param room the room the line runs through.
     */
    fun plan(drops: List<DominoDrop>, room: RoomProbe): Planned {
        if (drops.size < 2) return Planned(drops, emptyList())
        val grounds = drops.map { room.below(it.x, it.z, it.fromHeight) }
        // How far along the line each drop is.
        val along = FloatArray(drops.size)
        for (i in 1 until drops.size) along[i] = along[i - 1] + distance(drops[i - 1], drops[i])

        class Placed(val slide: Slide, val from: Float, val to: Float, val pusherAt: Float, val catcherAt: Float)

        val placed = ArrayList<Placed>()
        val refused = ArrayList<Refused>()
        var i = 0
        while (i < drops.size - 1) {
            val here = i++
            if (placed.isNotEmpty() && along[here + 1] <= placed.last().to) continue
            val a = grounds[here] ?: continue
            val b = grounds[here + 1] ?: continue
            if (a.height - b.height <= Slide.FROM / 2f) continue
            // Measure the top and the floor a little way from the edge, where the ground is level:
            // right at it the scan finds a rounded edge or a lip, which is neither.
            val high = (here downTo maxOf(0, here - LOOK_BACK)).firstOrNull { grounds[it]?.flat == true } ?: continue
            val top = grounds[high]!!.height
            val low =
                (here + 1..minOf(drops.size - 1, here + LOOK_AHEAD)).firstOrNull {
                    val g = grounds[it]
                    g != null && g.flat && top - g.height > Slide.FROM
                }
            if (low == null) {
                if (top - b.height > Slide.FROM) refused.add(Refused(Why.NO_ROOM, "a drop at ${drops[here + 1]}: no level floor after it"))
                continue
            }
            val bottom = grounds[low]!!.height
            val drop = top - bottom
            if (drop > Slide.MOST) {
                refused.add(Refused(Why.TOO_HIGH, "a drop of ${"%.2f".format(drop)} m at ${drops[low]}: too high"))
                i = low
                continue
            }
            val from = drops[high]
            val to = drops[low]
            val heading = Vec3(to.x - from.x, 0f, to.z - from.z).normalized()
            if (heading == Vec3.ZERO) continue
            // Find the edge between them: the last point that still has the top under it.
            var lo = 0f
            var hi = 1f
            repeat(EDGE_STEPS) {
                val mid = (lo + hi) / 2f
                val ground = room.below(from.x + (to.x - from.x) * mid, from.z + (to.z - from.z) * mid, from.fromHeight)
                if (ground != null && abs(ground.height - top) <= SAME_HEIGHT) lo = mid else hi = mid
            }
            val edge = Vec3(from.x + (to.x - from.x) * lo, top, from.z + (to.z - from.z) * lo)
            i = low
            val slide = Slide(edge, heading, top, bottom)
            val misfit = misfit(slide, room)
            if (misfit != null) {
                refused.add(Refused(Why.NO_ROOM, "a drop of ${"%.2f".format(drop)} m at $edge: $misfit"))
                continue
            }
            val edgeAlong = along[high] + (along[low] - along[high]) * lo
            val pusherAt = edgeAlong + slide.pusherAlong
            val catcherAt = edgeAlong + slide.catcherAlong
            placed.add(Placed(slide, pusherAt - KEEP_CLEAR * DominoSpec.SPACING, catcherAt + KEEP_CLEAR * DominoSpec.SPACING, pusherAt, catcherAt))
        }
        if (placed.isEmpty()) return Planned(drops, emptyList(), refused)

        // Every drop the chutes do not take the place of, with the pushers and the catchers, in order.
        val kept = ArrayList<Pair<Float, DominoDrop>>()
        drops.forEachIndexed { i, drop -> if (placed.none { along[i] >= it.from && along[i] <= it.to }) kept.add(along[i] to drop) }
        for (p in placed) {
            kept.add(p.pusherAt to p.slide.pusher)
            // A catcher only where the line goes on: a ball that ends the line just rolls away.
            if (along.last() > p.to) kept.add(p.catcherAt to p.slide.catcher)
        }
        kept.sortBy { it.first }
        return Planned(kept.map { it.second }, placed.map { it.slide }, refused)
    }

    /**
     * True when [slide] can stand where it is: its landing rests on the furniture, the floor is
     * level and free where the chute comes down onto it and where the catcher stands, and
     * nothing stands in the ball's way.
     */
    fun fits(slide: Slide, room: RoomProbe): Boolean = misfit(slide, room) == null

    /** Why [slide] cannot stand where it is, in a few words, or null when it can: see [fits]. */
    fun misfit(slide: Slide, room: RoomProbe): String? {
        val back = slide.at(slide.landingStart, 0f)
        val onTop = room.below(back.x, back.z, slide.top + LOOK_FROM)
        if (onTop == null || abs(onTop.height - slide.top) > SAME_HEIGHT) return "its landing is not on the top (${onTop?.height})"
        // Under the slope only floor, or things well below the chute's underside.
        var along = CHECK_EVERY
        while (along < slide.slopeEnd) {
            val spot = slide.at(along, slide.bottom)
            val underside = slide.surfaceAt(along) - Slide.PLANK - UNDER_CLEARANCE
            val ground = room.below(spot.x, spot.z, slide.top + LOOK_FROM)
            if (ground != null && ground.height > underside) return "something under the slope ${"%.2f".format(along)} m out, at ${ground.height}"
            along += CHECK_EVERY
        }
        along = slide.slopeEnd
        while (along <= slide.catcherAlong + DominoSpec.THICKNESS) {
            val spot = slide.at(along, slide.bottom)
            val ground = room.below(spot.x, spot.z, slide.bottom + LOOK_FROM) ?: return "no floor ${"%.2f".format(along)} m out"
            if (!ground.flat || abs(ground.height - slide.bottom) > SAME_HEIGHT) {
                return "the floor is not clear ${"%.2f".format(along)} m out (${ground.height}${if (ground.flat) "" else ", not flat"})"
            }
            along += CHECK_EVERY
        }
        // The ball's way: along the middle of the chute, and along both sides, at the ball's middle.
        val across = Vec3(-slide.heading.z, 0f, slide.heading.x) * (Slide.INNER / 2f)
        val path = slide.profile.map { (s, y) -> slide.at(s, y + Slide.BALL_RADIUS) } + slide.at(slide.catcherAlong, slide.bottom + Slide.BALL_RADIUS)
        for (side in floatArrayOf(0f, -1f, 1f)) {
            for ((from, to) in path.zipWithNext()) {
                if (!room.isOpen(from + across * side, to + across * side)) return "something in the ball's way between $from and $to"
            }
        }
        return null
    }

    private fun distance(a: DominoDrop, b: DominoDrop): Float {
        val dx = b.x - a.x
        val dz = b.z - a.z
        return sqrt(dx * dx + dz * dz)
    }

    /** Heights closer than this, in metres, are the same surface. */
    private const val SAME_HEIGHT = 0.035f

    /** How far above a place the ground under it is looked for, in metres. */
    private const val LOOK_FROM = 0.3f

    /** How much room there must be under the slope, in metres. */
    private const val UNDER_CLEARANCE = 0.01f

    /** How often the floor under the bottom of a chute is checked, in metres. */
    private const val CHECK_EVERY = 0.05f

    /** Halvings used to find an edge between two dominoes a few centimetres apart: to well under a millimetre. */
    private const val EDGE_STEPS = 9

    /** How many dominoes back from a drop, and forward, level ground is looked for to measure the top and the floor. */
    private const val LOOK_BACK = 4
    private const val LOOK_AHEAD = 8

    /** Dominoes of the line closer than this many spacings to a pusher or a catcher are left out. */
    private const val KEEP_CLEAR = 0.6f
}
