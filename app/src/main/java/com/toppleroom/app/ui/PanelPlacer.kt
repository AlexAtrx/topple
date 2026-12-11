package com.toppleroom.app.ui

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.PanelFrame
import com.toppleroom.app.core.PanelPlacement
import com.toppleroom.app.core.PanelSize
import com.toppleroom.app.core.RoomSight
import com.toppleroom.app.core.Vec3
import com.toppleroom.app.core.Viewpoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Keeps the control panel where the player can press it.
 *
 * The panel stays put in the room while it is in view and both eyes can see all of it. When
 * something real comes between it and the player (they walked round a corner, or the room scan
 * filled in a wall), or when the player has turned or walked away from it, it glides to a clear
 * place in front of them. [PanelPlacement] holds the rules; this class reads the head position,
 * asks the room, and moves the entity.
 *
 * @param viewpoint where the player's head is now, or null when that is unknown.
 * @param room what is in the way between two points of the room.
 */
internal class PanelPlacer(private val viewpoint: () -> Viewpoint?, private val room: RoomSight) {

    /** The panel's entity, once the stage has made it. */
    private var entity: Entity? = null

    /** The panel's size at scale 1, as it was last laid out. */
    var size = PanelSize(0.448f, 0.194f)

    /** True while a pinch is held, so the panel never slides away from under it. */
    private var pinching = false
    private var pinchedFor = 0f

    /** Where the panel is heading, and how large it is drawn there. Null until first placed. */
    private var goal: Vec3? = null
    private var goalScale = STARTING_SCALE

    /** Where it is now, on its way there. */
    private var position = STARTING_PLACE
    private var scale = STARTING_SCALE
    private var yaw = STARTING_YAW

    /** What the entity was last told, so it is only told again when something changed. */
    private var shownPosition: Vec3? = null
    private var shownScale = 0f
    private var shownYaw = 0f

    private var sinceCheck = 0f
    private var blockedFor = 0f
    private var lostFor = 0f
    private var held = false

    /** Seconds still to wait before looking for a better place again, after finding none. */
    private var resting = 0f

    /** Where the last pinch that was meant for the panel landed instead, and how long ago. */
    private var rescuedAt: Vec3? = null
    private var sinceRescue = 0f

    /** The panel as it floats right now. */
    val frame: PanelFrame
        get() = PanelFrame(position, yaw, size.width * scale, size.height * scale)

    /** Puts the entity at its starting place, used until the head position is known. */
    fun show(panel: Entity) {
        entity = panel
        shownPosition = null
        apply()
    }

    /** Tells the placer that a pinch began ([held] true) or ended, on the panel or on the room. */
    fun pinch(held: Boolean) {
        pinching = held
        pinchedFor = 0f
    }

    /** Call every frame with the seconds since the last one. */
    fun onFrame(deltaSeconds: Float) {
        if (pinching) {
            // A release can go missing (the hand left tracking); do not wait for it for ever.
            pinchedFor += deltaSeconds
            if (pinchedFor > LONGEST_PINCH) pinching = false
        }
        sinceRescue += deltaSeconds
        val view = viewpoint() ?: return
        if (goal == null) {
            settle(PanelPlacement.choose(view, size, room), glide = false, "first placed")
        } else if (resting > 0f) {
            resting -= deltaSeconds
        } else if (!held) {
            sinceCheck += deltaSeconds
            if (sinceCheck >= CHECK_SECONDS) {
                val place = restingFrame(view)
                blockedFor =
                    if (PanelPlacement.isReachable(view, place, 0f, room)) 0f else blockedFor + sinceCheck
                lostFor = if (PanelPlacement.isInView(view, place)) 0f else lostFor + sinceCheck
                sinceCheck = 0f
                if (!pinching) {
                    if (blockedFor >= BLOCKED_PATIENCE) {
                        moveIfBetter(view, "something real was in front of it")
                    } else if (lostFor >= LOST_PATIENCE) {
                        moveIfBetter(view, "the player had left it behind")
                    }
                }
            }
        }
        glide(deltaSeconds, view)
    }

    /**
     * True when a pinch that left [eye] and landed on something real at [landedAt] was meant for
     * the panel: the panel lies farther along the same line of sight. A second pinch on the same
     * spot moments later is the same attempt (people click twice when nothing seems to happen),
     * so it counts too, although the panel has already moved away.
     */
    fun wasMeantForPanel(eye: Vec3, landedAt: Vec3): Boolean {
        val before = rescuedAt
        if (before != null && sinceRescue < SECOND_TRY_SECONDS && (landedAt - before).length < SECOND_TRY_REACH) {
            return true
        }
        val panelDistance = frame.crossingDistance(eye, landedAt) ?: return false
        if ((landedAt - eye).length >= panelDistance - 0.01f) return false
        rescuedAt = landedAt
        sinceRescue = 0f
        return true
    }

    /** Moves the panel to a clear place in front of the player now, without waiting for the next check. */
    fun bringBack(why: String) {
        val view = viewpoint() ?: return
        held = false
        settle(PanelPlacement.choose(view, size, room), glide = true, why)
    }

    /**
     * Debug: puts the panel at [at], wherever that is. With [hold] it stays there until
     * [bringBack] is called; without, it is left to look after itself from there.
     */
    fun put(at: Vec3, hold: Boolean) {
        val view = viewpoint()
        val distance = if (view == null) PanelPlacement.PREFERRED_DISTANCE else (at - view.position).length
        held = hold
        goal = at
        goalScale = PanelPlacement.scaleAt(distance)
        position = at
        scale = goalScale
        sinceCheck = 0f
        blockedFor = 0f
        lostFor = 0f
        resting = 0f
        if (view != null) yaw = PanelPlacement.yawFacing(view.position - at)
        apply()
        Log.i(TAG, "panel put at $at" + if (hold) " and held there" else "")
    }

    /**
     * Debug: puts the panel behind the nearest wall or piece of furniture that hides all of it,
     * which is where it must never stay. @return false when there is nothing to hide behind.
     */
    fun hide(hold: Boolean): Boolean {
        val view = viewpoint() ?: return false
        var hidingPlace: Vec3? = null
        var nearest = Float.MAX_VALUE
        val ahead = Vec3(view.forward.x, 0f, view.forward.z).normalized()
        val side = Vec3(-ahead.z, 0f, ahead.x)
        for (bearing in -80..80 step 10) {
            for (tilt in HIDING_TILTS) {
                val turn = Math.toRadians(bearing.toDouble())
                val lift = Math.toRadians(tilt.toDouble())
                val direction =
                    (ahead * cos(turn).toFloat() + side * sin(turn).toFloat()) * cos(lift).toFloat() +
                        Vec3.UP * sin(lift).toFloat()
                val obstacle =
                    room.firstObstacle(view.position, view.position + direction * HIDING_RANGE) ?: continue
                if (obstacle >= nearest || obstacle < PanelPlacement.TOO_NEAR) continue
                val behind = PanelPlacement.frameAt(view.position, direction, obstacle + BEHIND, size)
                if (PanelPlacement.hiddenShare(view, behind, room) < 1f) continue
                // A scripted test has to be able to aim at it, so all of it must be within the view.
                val corners = listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)
                val allInView =
                    corners.all { (u, v) ->
                        val seen = view.sees(behind.pointAt(u, v))
                        seen != null && abs(seen.right) < HIDING_VIEW && abs(seen.up) < HIDING_VIEW
                    }
                if (!allInView) continue
                nearest = obstacle
                hidingPlace = behind.centre
            }
        }
        put(hidingPlace ?: return false, hold)
        return true
    }

    /** Debug: one line on where the panel is and whether the player can press it. */
    fun describe(): String {
        val view = viewpoint() ?: return "panel at $position, head position unknown"
        val place = restingFrame(view)
        val distance = (place.centre - view.position).length
        return "panel at ${place.centre}, ${"%.2f".format(distance)} m from the head, " +
            "reachable=${PanelPlacement.isReachable(view, place, 0f, room)} " +
            "hidden=${"%.2f".format(PanelPlacement.hiddenShare(view, place, room))} " +
            "inView=${PanelPlacement.isInView(view, place)} held=$held"
    }

    /** The panel as it will float once it has finished gliding, turned toward the player. */
    private fun restingFrame(view: Viewpoint): PanelFrame {
        val at = goal ?: position
        return PanelFrame(at, PanelPlacement.yawFacing(view.position - at), size.width * goalScale, size.height * goalScale)
    }

    /**
     * Moves the panel to the best place there is now. When that is where it already is (nothing
     * better exists, as when the player looks at the ceiling or stands boxed in), it stays, and
     * the search is left alone for a moment instead of being repeated at every check.
     */
    private fun moveIfBetter(view: Viewpoint, why: String) {
        val place = PanelPlacement.choose(view, size, room)
        val current = goal
        if (current != null && (place.centre - current).length < SAME_PLACE) {
            sinceCheck = 0f
            blockedFor = 0f
            lostFor = 0f
            resting = RETRY_SECONDS
        } else {
            settle(place, glide = true, why)
        }
    }

    private fun settle(place: PanelFrame, glide: Boolean, why: String) {
        goal = place.centre
        goalScale = place.width / size.width
        if (!glide) {
            position = place.centre
            scale = goalScale
        }
        sinceCheck = 0f
        blockedFor = 0f
        lostFor = 0f
        resting = 0f
        val head = viewpoint()?.position
        val distance = if (head == null) 0f else (place.centre - head).length
        Log.i(TAG, "panel placed at ${place.centre}, ${"%.2f".format(distance)} m from the head: $why")
    }

    private fun glide(deltaSeconds: Float, view: Viewpoint) {
        val target = goal ?: return
        val ease = 1f - exp(-deltaSeconds / GLIDE_SECONDS)
        position = if ((target - position).length < 0.002f) target else Vec3.lerp(position, target, ease)
        scale = if (abs(goalScale - scale) < 0.002f) goalScale else scale + (goalScale - scale) * ease
        // Always turned toward the player, also while they walk around it.
        yaw = PanelPlacement.yawFacing(view.position - position)
        apply()
    }

    private fun apply() {
        val panel = entity ?: return
        val last = shownPosition
        val unchanged =
            last != null &&
                (position - last).length < 0.0005f &&
                abs(yaw - shownYaw) < 0.2f &&
                abs(scale - shownScale) < 0.001f
        if (unchanged) return
        panel.components.set(
            TransformComponent(
                Vector3(position.x, position.y, position.z),
                EulerAngles(0f, yaw, 0f),
                Vector3(scale, scale, scale),
            )
        )
        shownPosition = position
        shownYaw = yaw
        shownScale = scale
    }

    private companion object {
        const val TAG = "Topple.Panel"

        /** Where the panel waits until the head position is known: ahead and to the left of where the app started. */
        val STARTING_PLACE = Vec3(-0.45f, 1.2f, -1.0f)
        const val STARTING_YAW = 24f
        const val STARTING_SCALE = 0.85f

        /** How often the panel's place is checked, in seconds. */
        const val CHECK_SECONDS = 0.15f

        /** How long the panel may stay hidden behind something real before it moves, in seconds. */
        const val BLOCKED_PATIENCE = 0.3f

        /** How long the panel may stay out of view before it follows the player, in seconds. */
        const val LOST_PATIENCE = 1.2f

        /** A new place nearer than this to the old one, in metres, is the same place. */
        const val SAME_PLACE = 0.03f

        /** How long to wait before searching again after a search found nowhere better, in seconds. */
        const val RETRY_SECONDS = 1f

        /** A pinch held longer than this, in seconds, is taken to have ended unnoticed. */
        const val LONGEST_PINCH = 6f

        /** A pinch within this many seconds and metres of one that was meant for the panel is the same attempt. */
        const val SECOND_TRY_SECONDS = 3f
        const val SECOND_TRY_REACH = 0.12f

        /** Debug: how far to look for something to hide behind, and how far behind it to go, in metres. */
        const val HIDING_RANGE = 2.5f
        const val BEHIND = 0.35f
        val HIDING_TILTS = intArrayOf(-45, -30, -15, 0)
        const val HIDING_VIEW = 0.7f

        /** How quickly the panel glides to a new place: it covers most of the way in about this long, in seconds. */
        const val GLIDE_SECONDS = 0.12f
    }
}
