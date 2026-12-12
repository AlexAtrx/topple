package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.plane.PlaneOrientation
import com.pico.spatial.sense.plane.PlaneTrackingManager
import com.toppleroom.app.core.Vec3
import java.util.UUID

/**
 * The flat surfaces the headset has recognised in the room, with what each one is: the floor, a
 * table, a bed. The room scan ([RoomColliders]) says where things are; this says what they are.
 *
 * @param root positions are given in this entity's coordinates, the same as everything else in
 *   the game.
 */
internal class RoomSurfaces(private val root: Entity) {
    /**
     * One recognised surface.
     *
     * @property label what the headset says it is, in its own words (FLOOR, TABLE, BED, ...).
     * @property facesUp true for a surface something could stand on.
     * @property centre the middle of it.
     * @property outline its corners, in order around it.
     */
    class Plane(val label: String, val facesUp: Boolean, val centre: Vec3, val outline: List<Vec3>)

    private val planes = HashMap<UUID, Plane>()
    private var subscription: Cancellable? = null

    val all: List<Plane>
        get() = planes.values.toList()

    fun start() {
        if (subscription != null) return
        subscription =
            PlaneTrackingManager.subscribeAnchorUpdate { update ->
                val anchor = update.anchor
                if (update.event == AnchorUpdate.Event.REMOVED) {
                    planes.remove(anchor.anchorUUID)
                    return@subscribeAnchorUpdate
                }
                runCatching {
                        // The anchor is given in the headset's own space; bring it into the game's.
                        val position = root.convertPositionFrom(anchor.transform.position, null)
                        val rotation = root.convertRotationFrom(anchor.transform.rotation.toQuat(), null)
                        val outline = anchor.vertices.map { (rotation.rotateVector(it) + position).toVec3() }
                        planes[anchor.anchorUUID] =
                            Plane(
                                label = anchor.semantics.toString(),
                                facesUp = anchor.planeOrientation == PlaneOrientation.HORIZONTAL_UPWARD,
                                centre = position.toVec3(),
                                outline = outline,
                            )
                    }
                    .onFailure { Log.e(TAG, "could not read a recognised surface", it) }
            }
        runCatching { PlaneTrackingManager.start() }
            .onFailure { Log.e(TAG, "surface recognition did not start", it) }
    }

    fun stop() {
        subscription?.cancel()
        subscription = null
        runCatching { PlaneTrackingManager.stop() }
        planes.clear()
    }

    private companion object {
        const val TAG = "Topple.Room"
    }
}
