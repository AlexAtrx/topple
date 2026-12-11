package com.toppleroom.app.ui

import android.util.Log
import com.pico.spatial.core.ecs.AnchorComponent
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.PanelFrame
import com.toppleroom.app.core.PanelPlacement
import com.toppleroom.app.core.PanelSize
import com.toppleroom.app.core.RoomSight
import com.toppleroom.app.core.Viewpoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Hangs the control panel on the player's head: at the top of their view, the same size whatever
 * they do, there the instant they turn.
 *
 * The headset keeps the panel in place by itself (it hangs from an anchor on the camera), so
 * there is nothing to do per frame except watch for real things getting in front of it. When a
 * wall or a leaf comes between the eyes and the panel it is drawn in closer, because a pinch
 * lands on the first thing in its way. [PanelPlacement] holds the rules.
 *
 * @param viewpoint where the player's head is now, or null when that is unknown.
 * @param room what is in the way between two points of the room.
 */
internal class PanelPlacer(private val viewpoint: () -> Viewpoint?, private val room: RoomSight) {

    /** The panel's size at scale 1, as it was last laid out. */
    var size = PanelSize(0.5f, 0.14f)
        set(value) {
            field = value
            apply()
        }

    private var panel: Entity? = null

    /** How far out the panel floats now, and how far out it is heading. */
    private var distance = PanelPlacement.DISTANCES.first()
    private var wanted = distance

    /** Debug: a distance the panel is held at whatever is in the way. */
    private var held: Float? = null

    private var pinching = false
    private var pinchedFor = 0f
    private var sinceCheck = 0f
    private var roomierFor = 0f

    /**
     * Hangs [panel] from the player's head.
     *
     * @return the entity to add to the stage; the panel rides on it.
     */
    fun mount(panel: Entity): Entity {
        val head = AnchorEntity(AnchorTarget.createCameraTarget())
        head.setName("head")
        head.components[AnchorComponent::class.java]?.trackingMode = AnchorComponent.TrackingMode.CONTINUOUS
        head.addChild(panel)
        this.panel = panel
        apply()
        return head
    }

    /** The panel as it floats in the room right now, or null while the head position is unknown. */
    fun frame(): PanelFrame? = viewpoint()?.let { PanelPlacement.frameAt(it, distance, size) }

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
        sinceCheck += deltaSeconds
        if (sinceCheck >= CHECK_SECONDS && !pinching) {
            val view = viewpoint()
            if (view != null) choose(view, sinceCheck)
            sinceCheck = 0f
        }
        if (distance != wanted) {
            val ease = 1f - exp(-deltaSeconds / GLIDE_SECONDS)
            distance = if (abs(wanted - distance) < 0.003f) wanted else distance + (wanted - distance) * ease
            apply()
        }
    }

    /**
     * Debug: holds the panel [metres] from the eyes, even behind a wall, or lets it choose its
     * own distance again when [metres] is null.
     */
    fun hold(metres: Float?) {
        held = metres
        if (metres != null) {
            wanted = metres
            distance = metres
            apply()
        }
        Log.i(TAG, if (metres == null) "panel free to choose its distance" else "panel held $metres m out")
    }

    /** Debug: one line on where the panel is and whether the player can reach it. */
    fun describe(): String {
        val view = viewpoint() ?: return "panel ${"%.2f".format(distance)} m out, head position unknown"
        val place = PanelPlacement.frameAt(view, distance, size)
        return "panel ${"%.2f".format(distance)} m out at ${place.centre}, " +
            "reachable=${PanelPlacement.isReachable(view, place, 0f, room)} " +
            "hidden=${"%.2f".format(PanelPlacement.hiddenShare(view, place, room))} held=${held != null}"
    }

    /**
     * Comes closer at once when something real is in front of the panel; moves back out only
     * after the farther place has stayed clear for a moment, so it does not hop in and out.
     */
    private fun choose(view: Viewpoint, elapsed: Float) {
        if (held != null) return
        val clear = PanelPlacement.distanceFor(view, size, room)
        when {
            clear < wanted -> {
                Log.i(TAG, "panel drawn in to $clear m: something real was in front of it")
                wanted = clear
                roomierFor = 0f
            }
            clear > wanted -> {
                roomierFor += elapsed
                if (roomierFor >= ROOMIER_PATIENCE) {
                    Log.i(TAG, "panel let out to $clear m")
                    wanted = clear
                    roomierFor = 0f
                }
            }
            else -> roomierFor = 0f
        }
    }

    /** Puts the panel where it belongs for the current distance, as seen from the head. */
    private fun apply() {
        val entity = panel ?: return
        val offset = PanelPlacement.offsetAt(distance)
        val scale = PanelPlacement.scaleAt(distance, size)
        // Leaning back about the head's left-to-right axis, so that it faces the eyes squarely.
        val lean = Quat(sin(PanelPlacement.TILT / 2f), 0f, 0f, cos(PanelPlacement.TILT / 2f))
        entity.components.set(
            TransformComponent(Vector3(offset.x, offset.y, offset.z), lean, Vector3(scale, scale, scale))
        )
    }

    private companion object {
        const val TAG = "Topple.Panel"

        /** How often the way to the panel is checked, in seconds. */
        const val CHECK_SECONDS = 0.15f

        /** How long a farther place must stay clear before the panel moves out to it, in seconds. */
        const val ROOMIER_PATIENCE = 0.6f

        /** A pinch held longer than this, in seconds, is taken to have ended unnoticed. */
        const val LONGEST_PINCH = 6f

        /** How quickly the panel glides to a new distance: most of the way in about this long, in seconds. */
        const val GLIDE_SECONDS = 0.08f
    }
}
