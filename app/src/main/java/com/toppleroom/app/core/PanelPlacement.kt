package com.toppleroom.app.core

import kotlin.math.atan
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
 * The panel rides with the player's head, at the top of their view, and always looks the same
 * size: wherever they turn or however far they step back, the buttons are where they were.
 *
 * One thing can still spoil it. A pinch goes to whatever the line of sight meets first, and the
 * scanned walls and furniture take pinches too (that is how dominoes are placed). A panel with a
 * wall or a leaf in front of it cannot be pressed: the pinch lands on the obstacle, although the
 * panel, drawn on top of the camera picture, looks reachable. So the panel floats as far out as
 * both eyes still have a clear line to all of it, and comes closer to the face when something
 * real gets in the way.
 */
object PanelPlacement {
    /**
     * How far above the centre of view the middle of the panel sits, as a tangent: about 29
     * degrees. High enough to be out of the way, low enough that all of it fits both the
     * emulator's square window and a 16:9 recording, which shows less above and below.
     */
    const val ABOVE_CENTRE = 0.56f

    /** How wide the panel looks, whatever its distance: the tangent of half its width, about 30 degrees across. */
    const val HALF_WIDTH = 0.27f

    /** The distances from the eyes at which the panel may float, farthest first, in metres. */
    val DISTANCES = floatArrayOf(0.55f, 0.44f, 0.35f, 0.28f, 0.22f)

    /** Free space wanted between the panel and the nearest real thing behind it, in metres. */
    const val CLEARANCE = 0.03f

    /** How far the panel leans back so that it faces the eyes squarely, in radians. */
    val TILT: Float = atan(ABOVE_CENTRE)

    /** Across the panel and a little past its edges, so nothing grazes a button from the side. */
    private val ACROSS = floatArrayOf(-1.08f, -0.54f, 0f, 0.54f, 1.08f)
    private val UPWARD = floatArrayOf(-1.2f, 0f, 1.2f)

    /** How large to draw the panel [distance] metres away so that it looks [HALF_WIDTH] wide. */
    fun scaleAt(distance: Float, size: PanelSize): Float = 2f * HALF_WIDTH * distance / size.width

    /**
     * Where the middle of the panel is as the head sees it, [distance] metres away: metres to the
     * right, up and back (so in front is negative).
     */
    fun offsetAt(distance: Float): Vec3 = Vec3(0f, distance * sin(TILT), -distance * cos(TILT))

    /** The panel floating [distance] metres from the eyes of a player at [view]. */
    fun frameAt(view: Viewpoint, distance: Float, size: PanelSize): PanelFrame {
        val scale = scaleAt(distance, size)
        val toPanel = view.forward * cos(TILT) + view.up * sin(TILT)
        return PanelFrame(
            centre = view.position + toPanel * distance,
            across = view.right,
            upward = view.up * cos(TILT) - view.forward * sin(TILT),
            width = size.width * scale,
            height = size.height * scale,
        )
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
     * How far out the panel should float right now: the farthest of [DISTANCES] at which the
     * player can reach all of it, or the nearest of them when none is clear (a face against a
     * wall, a head among the leaves of a plant).
     */
    fun distanceFor(view: Viewpoint, size: PanelSize, room: RoomSight): Float =
        DISTANCES.firstOrNull { isReachable(view, frameAt(view, it, size), CLEARANCE, room) }
            ?: DISTANCES.last()
}
