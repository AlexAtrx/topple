package com.toppleroom.app.ui

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.PanelFollower
import com.toppleroom.app.core.PanelFrame
import com.toppleroom.app.core.PanelPlacement
import com.toppleroom.app.core.PanelSize
import com.toppleroom.app.core.RoomSight
import com.toppleroom.app.core.Vec3
import com.toppleroom.app.core.Viewpoint
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Shows the control panel where [PanelFollower] says it belongs: a thing in the room that stays
 * put while the player looks around a little, and glides back beside them when they turn, walk
 * off or step back, or when something real gets in front of it.
 *
 * This class reads the head position every frame, lets the follower decide, and moves the
 * entity, always turned to face the player.
 *
 * @param viewpoint where the player's head is now, or null when that is unknown.
 * @param room what is in the way between two points of the room.
 */
internal class PanelPlacer(private val viewpoint: () -> Viewpoint?, private val room: RoomSight) {
    private val follower = PanelFollower(room)

    /** The panel's size at scale 1, as it was last laid out. */
    var size: PanelSize
        get() = follower.size
        set(value) {
            follower.size = value
        }

    private var panel: Entity? = null

    /** Where it is drawn, gliding toward where it belongs. */
    private var position = STARTING_PLACE
    private var frame: PanelFrame? = null

    /** What the entity was last told, so it is only told again when something changed. */
    private var shownPosition: Vec3? = null
    private var shownYaw = 0f
    private var shownLean = 0f
    private var shownScale = 0f

    /**
     * Debug: the scale a held panel is drawn at, so that it looks its usual size from far away
     * and a test can still aim at it.
     */
    private var heldScale: Float? = null

    private var pinching = false
    private var pinchedFor = 0f
    private var lastHome = follower.home
    private var lastReach = follower.reach

    /** Takes charge of [panel], which waits in front of where the app started until the head position is known. */
    fun mount(panel: Entity) {
        this.panel = panel
        panel.components.set(
            TransformComponent(
                Vector3(position.x, position.y, position.z),
                Quat.identity(),
                Vector3(PanelPlacement.SCALE, PanelPlacement.SCALE, PanelPlacement.SCALE),
            )
        )
    }

    /** Debug: hides the panel, or shows it again, for pictures of what is behind it. */
    fun hide(hidden: Boolean) {
        panel?.enabled = !hidden
        Log.i(TAG, if (hidden) "panel hidden" else "panel shown")
    }

    /** The panel as it is drawn right now, or null while the head position is unknown. */
    fun frame(): PanelFrame? = frame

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
        val view = viewpoint() ?: return
        val first = follower.place == null
        // Never slides away from under a pinch.
        if (first || !pinching) follower.step(view, deltaSeconds)
        if (first) {
            position = follower.place ?: position
            Log.i(TAG, "panel first placed at $position")
        }
        if (follower.home != lastHome || follower.reach != lastReach) {
            lastHome = follower.home
            lastReach = follower.reach
            Log.i(TAG, "panel now rests at ${follower.home}, up to ${"%.2f".format(follower.reach)} m out")
        }
        glide(deltaSeconds, view)
    }

    /**
     * Debug: holds the panel [metres] from the eyes on the line it is on now, even behind a wall,
     * or lets it look after itself again when [metres] is null.
     */
    fun hold(metres: Float?) {
        val view = viewpoint()
        val now = follower.place
        if (metres == null || view == null || now == null) {
            heldScale = null
            follower.release()
            Log.i(TAG, "panel free again")
            return
        }
        heldScale = PanelPlacement.SCALE * metres / PanelPlacement.RESTING_DISTANCE
        val there = view.position + (now - view.position).normalized() * metres
        follower.hold(there)
        position = there
        Log.i(TAG, "panel held $metres m out")
    }

    /** Debug: one line on where the panel is and whether the player can see and reach it. */
    fun describe(): String {
        val view = viewpoint() ?: return "panel at $position, head position unknown"
        val at = follower.place ?: position
        val resting = restingFrame(view, at)
        return "panel ${"%.2f".format((at - view.position).length)} m away at $at, " +
            "reachable=${PanelPlacement.isReachable(view, resting, 0f, room)} " +
            "hidden=${"%.2f".format(PanelPlacement.hiddenShare(view, resting, room))} " +
            "inView=${PanelPlacement.isInView(view, resting)} atRest=${!follower.isReturning} held=${follower.isHeld}"
    }

    /** The panel as it will float at [at] once it has finished gliding there. */
    private fun restingFrame(view: Viewpoint, at: Vec3): PanelFrame =
        heldScale?.let { PanelPlacement.frameAt(view, at, size, it) } ?: PanelPlacement.frameAt(view, at, size)

    /** Moves what is drawn toward where the panel belongs, and keeps it facing the player. */
    private fun glide(deltaSeconds: Float, view: Viewpoint) {
        val target = follower.place ?: return
        val ease = 1f - exp(-deltaSeconds / GLIDE_SECONDS)
        position = if ((target - position).length < 0.002f) target else Vec3.lerp(position, target, ease)
        val now = restingFrame(view, position)
        frame = now
        // Turned about the upright axis to face the player, then leaned back or forward to face
        // their eyes squarely.
        val facing = now.facing
        val yaw = atan2(facing.x, facing.z)
        val lean = -asin(facing.y.coerceIn(-1f, 1f))
        val scale = heldScale ?: PanelPlacement.scaleAt((view.position - position).length)
        val last = shownPosition
        val unchanged =
            last != null &&
                (position - last).length < 0.0005f &&
                abs(yaw - shownYaw) < 0.003f &&
                abs(lean - shownLean) < 0.003f &&
                abs(scale - shownScale) < 0.001f
        if (unchanged) return
        val cy = cos(yaw / 2f)
        val sy = sin(yaw / 2f)
        val cl = cos(lean / 2f)
        val sl = sin(lean / 2f)
        panel?.components?.set(
            TransformComponent(
                Vector3(position.x, position.y, position.z),
                Quat(cy * sl, sy * cl, -sy * sl, cy * cl),
                Vector3(scale, scale, scale),
            )
        )
        shownPosition = position
        shownYaw = yaw
        shownLean = lean
        shownScale = scale
    }

    private companion object {
        const val TAG = "Topple.Panel"

        /** Where the panel waits until the head position is known: ahead and to the left of where the app started. */
        val STARTING_PLACE = Vec3(-0.35f, 1.2f, -1.0f)

        /** A pinch held longer than this, in seconds, is taken to have ended unnoticed. */
        const val LONGEST_PINCH = 6f

        /**
         * How quickly what is drawn catches up with where the panel belongs, in seconds. Only
         * enough to take the edge off a sudden pull on the leash; the follower does the gliding.
         */
        const val GLIDE_SECONDS = 0.06f
    }
}
