package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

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
 * Decides where the control panel floats.
 *
 * A pinch goes to whatever the player's line of sight meets first. The scanned walls and furniture
 * take pinches too (that is how dominoes are placed), so a panel with a wall, a plant or a table
 * edge in front of it cannot be pressed: the pinch lands on the obstacle and places a domino
 * instead. The panel is drawn on top of the camera picture regardless, so it still looks
 * reachable. The rules here keep it honest: the panel only ever goes where both eyes have a clear
 * line to all of it, and it is moved when that stops being true or when the player has left it
 * behind.
 */
object PanelPlacement {
    /** How far from the head the panel floats when there is room, in metres. */
    const val PREFERRED_DISTANCE = 1.0f

    /** The closest the panel is ever brought, in metres. */
    const val NEAREST_DISTANCE = 0.34f

    /** A clear place at least this far away is taken without looking for a roomier one. */
    const val ROOMY_DISTANCE = 0.6f

    /**
     * The panel's scale one metre away. The scale grows with distance, so the panel looks the same
     * size wherever it is, about 20 degrees wide.
     */
    const val SCALE_PER_METRE = 0.8f

    /** Free space wanted between the panel and the nearest real thing behind it, in metres. */
    const val CLEARANCE = 0.06f

    /**
     * How far off the centre of view the panel's middle may drift before it counts as lost, as a
     * tangent. 0.84 is 40 degrees, the edge of the emulator's window.
     */
    const val VIEW_EDGE = 0.84f

    /** Nearer or farther than this from the head, in metres, also counts as lost. */
    const val TOO_NEAR = 0.2f
    const val TOO_FAR = 2.0f

    /** The panel sits this many degrees above the line of sight of a player looking down at a table or the floor. */
    private const val ABOVE_LINE_OF_SIGHT = 12f

    /** ...but never lower or higher than this, in degrees above the horizon. */
    private const val LOWEST = -42f
    private const val HIGHEST = -14f

    private val DISTANCES = floatArrayOf(1.0f, 0.85f, 0.72f, 0.6f, 0.5f, 0.42f, NEAREST_DISTANCE)

    /**
     * Places to try, best first: degrees to the right of straight ahead, and degrees above the
     * usual height. Left first, where the panel has always been.
     */
    private val BEARINGS =
        listOf(-24f to 0f, 24f to 0f, -24f to 14f, 24f to 14f, 0f to 14f, 0f to -14f)

    /** Across the panel and a little past its edges, so nothing grazes a button from the side. */
    private val ACROSS = floatArrayOf(-1.15f, -0.58f, 0f, 0.58f, 1.15f)
    private val UPWARD = floatArrayOf(-1.3f, 0f, 1.3f)

    /** How large to draw the panel [distance] metres away. */
    fun scaleAt(distance: Float): Float = SCALE_PER_METRE * distance

    /** The yaw, in degrees, that turns a panel's front toward the direction [toward]. */
    fun yawFacing(toward: Vec3): Float =
        Math.toDegrees(atan2(toward.x.toDouble(), toward.z.toDouble())).toFloat()

    /** The panel floating [distance] metres from [head] along [direction], turned to face the head. */
    fun frameAt(head: Vec3, direction: Vec3, distance: Float, size: PanelSize): PanelFrame {
        val scale = scaleAt(distance)
        return PanelFrame(
            head + direction * distance,
            yawFacing(direction * -1f),
            size.width * scale,
            size.height * scale,
        )
    }

    /** The directions from the head in which the panel may be put, best first. */
    fun directions(view: Viewpoint): List<Vec3> {
        val ahead = levelHeading(view)
        val side = Vec3(-ahead.z, 0f, ahead.x) // to the player's right
        val pitch = Math.toDegrees(asin(view.forward.y.coerceIn(-1f, 1f).toDouble())).toFloat()
        val usual = (pitch + ABOVE_LINE_OF_SIGHT).coerceIn(LOWEST, HIGHEST)
        return BEARINGS.map { (bearing, higher) ->
            val turn = Math.toRadians(bearing.toDouble())
            val tilt = Math.toRadians((usual + higher).toDouble())
            val level = ahead * cos(turn).toFloat() + side * sin(turn).toFloat()
            level * cos(tilt).toFloat() + Vec3.UP * sin(tilt).toFloat()
        }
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

    /** True while the panel is in front of the player, inside their view and within easy range. */
    fun isInView(view: Viewpoint, frame: PanelFrame): Boolean {
        val distance = (frame.centre - view.position).length
        if (distance < TOO_NEAR || distance > TOO_FAR) return false
        val seen = view.sees(frame.centre) ?: return false
        return abs(seen.right) <= VIEW_EDGE && abs(seen.up) <= VIEW_EDGE
    }

    /**
     * The best place for the panel right now: the first direction with a clear, roomy spot, or
     * failing that the direction where it can float farthest from the player's face. When no
     * place at all is clear (the player is standing in a house plant, say), it goes close in
     * front, where the least of it is hidden.
     *
     * Directions outside the player's view are left out while any inside it will do: a panel
     * that cannot be seen is no better than one that cannot be reached.
     */
    fun choose(view: Viewpoint, size: PanelSize, room: RoomSight): PanelFrame {
        val all = directions(view)
        val visible = all.filter { isInView(view, frameAt(view.position, it, NEAREST_DISTANCE, size)) }
        val options = visible.ifEmpty { all }
        var best: PanelFrame? = null
        var bestDistance = 0f
        for (direction in options) {
            for (distance in DISTANCES) {
                if (distance <= bestDistance) break
                val frame = frameAt(view.position, direction, distance, size)
                if (isReachable(view, frame, CLEARANCE, room)) {
                    if (distance >= ROOMY_DISTANCE) return frame
                    best = frame
                    bestDistance = distance
                    break
                }
            }
        }
        return best
            ?: options
                .map { frameAt(view.position, it, NEAREST_DISTANCE, size) }
                .minBy { hiddenShare(view, it, room) }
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
}
