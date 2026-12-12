package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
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
    class Plane(
        val id: UUID,
        val label: String,
        val facesUp: Boolean,
        val centre: Vec3,
        val outline: List<Vec3>,
        internal val position: Vector3,
        internal val rotation: Quat,
    )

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
                                id = anchor.anchorUUID,
                                label = anchor.semantics.toString(),
                                facesUp = anchor.planeOrientation == PlaneOrientation.HORIZONTAL_UPWARD,
                                centre = position.toVec3(),
                                outline = outline,
                                position = position,
                                rotation = rotation,
                            )
                    }
                    .onFailure { Log.e(TAG, "could not read a recognised surface", it) }
            }
        runCatching { PlaneTrackingManager.start() }
            .onFailure { Log.e(TAG, "surface recognition did not start", it) }
    }

    /**
     * A see-through sheet lying exactly on the recognised surface called [id], in [color], to
     * show the player which surface is meant. Null when there is no such surface any more.
     *
     * @return the sheet, not yet added to the scene, and the material that colours it.
     */
    fun sheetOver(id: String, color: Color4): Pair<Entity, PhysicallyBasedMaterial>? {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return null
        val plane = planes[uuid] ?: return null
        return runCatching {
                val mesh = MeshResource.loadFromPlaneAnchor(uuid)
                val material = PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(color) }
                val sheet = ModelEntity(mesh, material)
                sheet.setName("sheet")
                sheet.components[TransformComponent::class.java]?.apply {
                    // A hair above the surface, so it is not lost in it.
                    setPosition(Vector3(plane.position.x, plane.position.y + 0.004f, plane.position.z))
                    setQuaternion(plane.rotation)
                }
                mesh.close()
                sheet to material
            }
            .onFailure { Log.w(TAG, "could not light up surface $id", it) }
            .getOrNull()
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
