package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** The size of the control panel when drawn at scale 1, in metres. */
data class PanelSize(val width: Float, val height: Float)

/**
 * A question put to the scanned room: going in a straight line from one point to another, how far
 * is it until something real is in the way? Null when the way is clear.
 */
fun interface RoomSight {
    fun firstObstacle(from: Vec3, to: Vec3): Float?
}

/**
 * A place where the panel may rest, relative to the player: [bearing] degrees to the right of
 * the way they face, [height] degrees above the horizon (so below it is negative).
 */
data class PanelHome(val bearing: Float, val height: Float)

/**
 * The rules for where the control panel floats. [PanelFollower] applies them over time.
 *
 * The panel is a thing in the room, not a sticker on the player's eyes: while they look around a
 * little it stays exactly where it is, which is what makes it restful to read and easy to aim
 * at. But it is on a leash. When the player turns, walks off or steps back, it is drawn along so
 * that it never leaves their view, and it glides back to its usual spot beside them: low and a
 * little to the left, below eye level, where it does not cover what they are working on.
 *
 * One more rule. A pinch goes to whatever the line of sight meets first, and the scanned walls
 * and furniture take pinches too (that is how dominoes are placed). A panel with a wall or a leaf
 * in front of it cannot be pressed, although it is drawn on top of the camera picture and looks
 * reachable. So the panel only rests where both eyes have a clear line to all of it: it takes
 * another of its places, or comes closer, when something real gets in the way.
 */
object PanelPlacement {
    /** How far from the eyes the panel first appears, in metres. */
    const val RESTING_DISTANCE = 0.95f

    /** It may end up this near or this far before it is pushed away or pulled along, in metres. */
    const val NEAREST = 0.8f
    const val FARTHEST = 1.15f

    /** The closest it is ever brought when things are in the way, in metres. */
    const val CLOSEST = 0.27f

    /** Closer than this it is in the player's face, and another side of the view is tried first. */
    const val COMFORTABLE = 0.55f

    /**
     * The places the panel may rest, best first. The usual one is a little to the left and well
     * below eye level, with about ten degrees to spare to the nearer end of its leash, so that a
     * glance to either side leaves it alone. The others are for when a wall or a table is in the
     * way there: the same on the right, then higher up.
     */
    val HOMES =
        listOf(
            PanelHome(-12f, -18f),
            PanelHome(12f, -18f),
            PanelHome(-12f, -5f),
            PanelHome(12f, -5f),
            PanelHome(0f, -5f),
        )

    /**
     * The leash: how far from the centre of view any part of the panel may drift, sideways and
     * up or down, as tangents (about 36 and 31 degrees). That keeps all of it visible, also in
     * the emulator's window, which shows 40 degrees either way, and in a 16:9 recording, which
     * shows about 36 degrees up and down.
     */
    const val VIEW_EDGE_SIDEWAYS = 0.74f
    const val VIEW_EDGE_UPWARD = 0.6f

    /** The panel's scale when it is [NEAREST] or farther away. Nearer than that it shrinks in step. */
    const val SCALE = 0.86f

    /** Free space wanted between the panel and the nearest real thing behind it, in metres. */
    const val CLEARANCE = 0.05f

    /** Across the panel and a little past its edges, so nothing grazes a button from the side. */
    private val ACROSS = floatArrayOf(-1.1f, -0.55f, 0f, 0.55f, 1.1f)
    private val UPWARD = floatArrayOf(-1.25f, 0f, 1.25f)

    /** Shorter distances to try when something is in the way, as shares of the present one. */
    private val NEARER = floatArrayOf(0.85f, 0.72f, 0.6f, 0.5f, 0.42f, 0.35f)

    /**
     * How large to draw the panel [distance] metres away. Its real size is fixed, as a thing in a
     * room should be, except when it has had to come closer than [NEAREST]: then it shrinks with
     * the distance, so that it does not fill the view.
     */
    fun scaleAt(distance: Float): Float = SCALE * minOf(1f, distance / NEAREST)

    /**
     * Where [home] is for a player at [view], drawn in as far as it takes to lie within their
     * view (someone looking straight down at the floor sees it lower than someone looking ahead).
     */
    fun placeOf(view: Viewpoint, home: PanelHome, size: PanelSize): Vec3 {
        val ahead = levelHeading(view)
        val side = Vec3(-ahead.z, 0f, ahead.x) // to the player's right
        val turn = Math.toRadians(home.bearing.toDouble())
        val tilt = Math.toRadians(home.height.toDouble())
        val level = ahead * cos(turn).toFloat() + side * sin(turn).toFloat()
        val direction = level * cos(tilt).toFloat() + Vec3.UP * sin(tilt).toFloat()
        return follow(view, view.position + direction * RESTING_DISTANCE, size)
    }

    /**
     * The best of [HOMES] for a player at [view]: the first where nothing real is between their
     * eyes and the panel. Null when none is clear.
     */
    fun bestHome(view: Viewpoint, size: PanelSize, room: RoomSight): PanelHome? =
        HOMES.firstOrNull { isReachable(view, frameAt(view, placeOf(view, it, size), size), CLEARANCE, room) }

    /**
     * How far from the centre of view the middle of the panel may be, [distance] metres away,
     * for all of it to stay inside the leash: a nearer panel looks larger, so its middle has to
     * stay closer in.
     */
    fun leashAt(distance: Float, size: PanelSize): ViewOffset {
        val scale = scaleAt(distance)
        val halfWide = atan(size.width * scale / 2f / distance)
        val halfTall = atan(size.height * scale / 2f / distance)
        return ViewOffset(
            right = tan(maxOf(0f, atan(VIEW_EDGE_SIDEWAYS) - halfWide)),
            up = tan(maxOf(0f, atan(VIEW_EDGE_UPWARD) - halfTall)),
        )
    }

    /**
     * Keeps the panel on its leash. Returns [place] itself while all of the panel is inside the
     * player's view and within range, and otherwise the nearest place where it is: the panel is
     * drawn along by the edge of the view, not snapped back to the middle.
     *
     * @param reach the farthest the panel may float right now; less than [FARTHEST] while
     *   something real is in the way farther out.
     */
    fun follow(view: Viewpoint, place: Vec3, size: PanelSize, reach: Float = FARTHEST): Vec3 {
        val toPlace = place - view.position
        val distance = toPlace.length
        val ahead = toPlace.dot(view.forward)
        val across = toPlace.dot(view.right)
        // Beside or behind the player there is no place in the view to speak of: bring it round
        // on the side it is on.
        val right = if (ahead > BESIDE) across / ahead else if (across >= 0f) Float.MAX_VALUE else -Float.MAX_VALUE
        val up = if (ahead > BESIDE) toPlace.dot(view.up) / ahead else 0f
        val keptDistance = distance.coerceIn(minOf(NEAREST, reach), reach)
        val leash = leashAt(keptDistance, size)
        val keptRight = right.coerceIn(-leash.right, leash.right)
        val keptUp = up.coerceIn(-leash.up, leash.up)
        val moved =
            abs(keptRight - right) > SETTLED || abs(keptUp - up) > SETTLED || abs(keptDistance - distance) > SETTLED
        var kept = if (moved) at(view, keptRight, keptUp, keptDistance) else place
        // The leash is worked out one direction at a time. Far out in a corner of the view a
        // corner of the panel can still poke past the edge; bring it in until none does.
        var inward = 1f
        while (inward > 0.4f && !isInView(view, frameAt(view, kept, size))) {
            inward *= 0.92f
            kept = at(view, keptRight * inward, keptUp * inward, keptDistance)
        }
        return kept
    }

    /**
     * The panel floating at [place], turned to face the eyes of a player at [view] squarely and
     * standing upright (its top edge level).
     *
     * @param scale how large it is drawn; by default what [scaleAt] gives for its distance.
     */
    fun frameAt(
        view: Viewpoint,
        place: Vec3,
        size: PanelSize,
        scale: Float = scaleAt((view.position - place).length),
    ): PanelFrame {
        val toEyes = (view.position - place).normalized()
        val level = Vec3.UP.cross(toEyes)
        // Straight above or below the head there is no upright: fall back on the player's right.
        val across = if (level.length < 1e-3f) view.right else level.normalized()
        return PanelFrame(place, across, toEyes.cross(across), size.width * scale, size.height * scale)
    }

    /**
     * True when both eyes have a clear line to every part of the panel, with [clearance] metres
     * to spare behind it.
     */
    fun isReachable(view: Viewpoint, frame: PanelFrame, clearance: Float, room: RoomSight): Boolean {
        for (eye in view.eyes) {
            for (u in ACROSS) {
                for (v in UPWARD) {
                    val point = frame.pointAt(u, v)
                    val beyond = point + (point - eye).normalized() * clearance
                    if (room.firstObstacle(eye, beyond) != null) return false
                }
            }
        }
        return true
    }

    /**
     * How much of the panel is hidden from the player by real things: 0 when both eyes see all of
     * it, 1 when neither sees any of it.
     */
    fun hiddenShare(view: Viewpoint, frame: PanelFrame, room: RoomSight): Float {
        var lines = 0
        var blocked = 0
        for (eye in view.eyes) {
            for (u in ACROSS) {
                for (v in UPWARD) {
                    lines++
                    if (room.firstObstacle(eye, frame.pointAt(u, v)) != null) blocked++
                }
            }
        }
        return blocked.toFloat() / lines
    }

    /**
     * True when all of the panel lies inside the player's view: no corner farther from its
     * centre than [sideways] to either side or [upward] up or down, as tangents. By default that
     * is the leash, with a little slack so that a panel resting at its very end counts as inside.
     */
    fun isInView(
        view: Viewpoint,
        frame: PanelFrame,
        sideways: Float = VIEW_EDGE_SIDEWAYS + SLACK,
        upward: Float = VIEW_EDGE_UPWARD + SLACK,
    ): Boolean =
        listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f).all { (u, v) ->
            val seen = view.sees(frame.pointAt(u, v))
            seen != null && abs(seen.right) < sideways && abs(seen.up) < upward
        }

    /**
     * How far out the panel can float on the line from the eyes to [place] with nothing real in
     * front of it: at most as far as [place] is, and never closer than [CLOSEST].
     */
    fun reachToward(view: Viewpoint, place: Vec3, size: PanelSize, room: RoomSight): Float {
        val toPlace = place - view.position
        val distance = toPlace.length
        val direction = toPlace.normalized()
        for (share in NEARER) {
            val nearer = maxOf(CLOSEST, distance * share)
            val frame = frameAt(view, view.position + direction * nearer, size)
            if (isReachable(view, frame, CLEARANCE, room)) return nearer
            if (nearer == CLOSEST) break
        }
        return CLOSEST
    }

    /** The point [distance] metres from the eyes that appears at ([right], [up]) in the player's view. */
    private fun at(view: Viewpoint, right: Float, up: Float, distance: Float): Vec3 {
        val direction = view.forward + view.right * right + view.up * up
        return view.position + direction * (distance / sqrt(1f + right * right + up * up))
    }

    /** Which way the player faces, ignoring how far up or down they look. */
    private fun levelHeading(view: Viewpoint): Vec3 {
        val level = Vec3(view.forward.x, 0f, view.forward.z)
        if (level.length >= 0.3f) return level.normalized()
        // Looking almost straight down or up: the top of the head points the way the body faces.
        val top = Vec3(view.up.x, 0f, view.up.z) * (if (view.forward.y < 0f) 1f else -1f)
        val heading = top.normalized()
        return if (heading == Vec3.ZERO) Vec3(0f, 0f, -1f) else heading
    }

    /** Closer in front than this, in metres, counts as beside or behind. */
    private const val BESIDE = 0.05f

    /** A panel this close to where it should be is left alone, so that it does not creep. */
    private const val SETTLED = 1e-4f

    /** How far past the leash a corner may be before the panel counts as out of view, as a tangent. */
    private const val SLACK = 0.03f
}
