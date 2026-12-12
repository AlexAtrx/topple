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

    /** A surface as the headset reported it, in its own space. */
    private class Reported(
        val id: UUID,
        val label: String,
        val facesUp: Boolean,
        val position: Vector3,
        val rotation: Quat,
        val vertices: List<Vector3>,
    )

    private val reported = HashMap<UUID, Reported>()
    private var subscription: Cancellable? = null

    /**
     * Every recognised surface, brought into the game's space now. Converting when asked rather
     * than when reported keeps them right if the game's space moves against the room: once a
     * launch reported the floor 1.6 m below where it was until the next report came.
     */
    val all: List<Plane>
        get() = reported.values.mapNotNull { inGame(it) }

    /** True when the headset has recognised a surface it calls [label], wherever it is. */
    fun has(label: String): Boolean = reported.values.any { it.label == label }

    private fun inGame(surface: Reported): Plane? =
        runCatching {
                val position = root.convertPositionFrom(surface.position, null)
                val rotation = root.convertRotationFrom(surface.rotation, null)
                Plane(
                    id = surface.id,
                    label = surface.label,
                    facesUp = surface.facesUp,
                    centre = position.toVec3(),
                    outline = surface.vertices.map { (rotation.rotateVector(it) + position).toVec3() },
                    position = position,
                    rotation = rotation,
                )
            }
            .onFailure { Log.e(TAG, "could not place a recognised surface", it) }
            .getOrNull()

    fun start() {
        if (subscription != null) return
        subscription =
            PlaneTrackingManager.subscribeAnchorUpdate { update ->
                val anchor = update.anchor
                if (update.event == AnchorUpdate.Event.REMOVED) {
                    reported.remove(anchor.anchorUUID)
                    return@subscribeAnchorUpdate
                }
                runCatching {
                        // Kept in the headset's own space; see [all].
                        reported[anchor.anchorUUID] =
                            Reported(
                                id = anchor.anchorUUID,
                                label = anchor.semantics.toString(),
                                facesUp = anchor.planeOrientation == PlaneOrientation.HORIZONTAL_UPWARD,
                                position = anchor.transform.position,
                                rotation = anchor.transform.rotation.toQuat(),
                                vertices = anchor.vertices.toList(),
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
        val plane = reported[uuid]?.let { inGame(it) } ?: return null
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
        reported.clear()
    }

    private companion object {
        const val TAG = "Topple.Room"
    }
}
