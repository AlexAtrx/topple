package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.PolygonFillMode
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.simulation.CollisionInfoDetailLevel
import com.pico.spatial.core.ecs.simulation.CollisionResponseMode
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.mesh.MeshTrackingManager
import java.util.UUID

/**
 * Turns the headset's scan of the room into invisible static colliders, so pieces can stand on
 * and fall across the user's real furniture.
 *
 * Each scanned chunk becomes one child of [parent]. Chunks the system re-reports unchanged are
 * not rebuilt: rebuilding a collider under standing dominoes would knock them over. But when the
 * game's space has shifted against the room since a chunk came in (the headset re-centred), the
 * chunk is moved back onto the room it stands for.
 */
class RoomColliders(private val parent: Entity, private val look: RoomLook? = null) {
    private class Chunk(val entity: Entity, val vertexCount: Int, val triangleCount: Int)

    private val chunks = HashMap<UUID, Chunk>()
    private var subscription: Cancellable? = null
    private var wireframe = false

    /** Number of room chunks that currently have a collider. */
    val chunkCount: Int
        get() = chunks.size

    /** Bumped whenever a collider is added, replaced or removed. Lets callers wait for the scan to settle. */
    var revision: Int = 0
        private set

    fun start() {
        if (subscription != null) return
        subscription =
            MeshTrackingManager.subscribeAnchorUpdate { update ->
                val anchor = update.anchor
                val id = anchor.anchorUUID
                if (update.event == AnchorUpdate.Event.REMOVED) {
                    chunks.remove(id)?.entity?.destroy()
                    revision++
                    return@subscribeAnchorUpdate
                }
                val vertexCount = anchor.vertices.size
                val triangleCount = anchor.indices.size / 3
                val existing = chunks[id]
                // Where the chunk belongs in the game's space now.
                val position = parent.convertPositionFrom(anchor.transform.position, null)
                val rotation = parent.convertRotationFrom(anchor.transform.rotation.toQuat(), null)
                if (
                    existing != null &&
                        existing.vertexCount == vertexCount &&
                        existing.triangleCount == triangleCount
                ) {
                    followTheRoom(existing.entity, position, rotation)
                    return@subscribeAnchorUpdate
                }
                runCatching {
                        existing?.entity?.destroy()
                        val mesh = MeshResource.loadFromMeshAnchor(id)
                        val entity = Entity()
                        entity.setName("$NAME_PREFIX$id")
                        entity.components.set(TransformComponent())
                        entity.components[TransformComponent::class.java]?.apply {
                            setPosition(position)
                            setQuaternion(rotation)
                        }
                        val shape = ShapeResource.createStaticMesh(mesh)
                        val surface = PhysicsMaterialResource(0.8f, 0.7f, 0.2f)
                        // No RigidBodyComponent: a collider without one is static.
                        entity.components.set(
                            CollisionComponent(
                                listOf(shape),
                                surface,
                                CollisionResponseMode.COLLIDER_FULL,
                                Layers.ROOM_FILTER,
                                CollisionInfoDetailLevel.BRIEF,
                            )
                        )
                        // Interactable, so that pinching a real surface reaches the app as a tap
                        // carrying the 3D point that was looked at.
                        entity.components.set(InteractableComponent())
                        look?.dressChunk(entity, mesh)
                        if (wireframe) showWireframe(entity, mesh)
                        parent.addChild(entity)
                        chunks[id] = Chunk(entity, vertexCount, triangleCount)
                        revision++
                        shape.close()
                        surface.close()
                        mesh.close()
                    }
                    .onFailure { Log.e(TAG, "could not build a collider for room chunk $id", it) }
            }
        runCatching { MeshTrackingManager.start() }
            .onFailure { Log.e(TAG, "room mesh tracking did not start", it) }
    }

    /**
     * Moves a chunk to where the room now says it is, if that is more than a centimetre or about
     * a degree away. Smaller differences are left alone, so that standing pieces stay put.
     */
    private fun followTheRoom(entity: Entity, position: Vector3, rotation: Quat) {
        val transform = entity.components[TransformComponent::class.java] ?: return
        val shift = (transform.position.toVec3() - position.toVec3()).length
        val now = transform.quaternion
        val alike = kotlin.math.abs(now.x * rotation.x + now.y * rotation.y + now.z * rotation.z + now.w * rotation.w)
        if (shift < MOVED && 1f - alike < TURNED) return
        transform.setPosition(position)
        transform.setQuaternion(rotation)
        revision++
        moved++
        val clock = System.currentTimeMillis()
        if (clock - lastMoveLog > 2000L) {
            lastMoveLog = clock
            Log.i(TAG, "room scan moved back onto the room by ${"%.3f".format(shift)} m ($moved chunk moves so far)")
        }
    }

    private var moved = 0
    private var lastMoveLog = 0L

    fun stop() {
        subscription?.cancel()
        subscription = null
        runCatching { MeshTrackingManager.stop() }
        chunks.values.forEach { it.entity.destroy() }
        chunks.clear()
        revision++
    }

    /**
     * Debug aid: draw the scanned room as a wireframe. Only affects chunks built after the call,
     * so set it before [start].
     */
    fun setWireframe(enabled: Boolean) {
        wireframe = enabled
    }

    private fun showWireframe(entity: Entity, mesh: MeshResource) {
        val material =
            UnlitMaterial.create().apply {
                setBaseColor(Color4(0.1f, 0.9f, 1f, 1f))
                setPolygonFillMode(PolygonFillMode.LINE)
            }
        entity.components.set(ModelComponent(mesh, material))
    }

    companion object {
        private const val TAG = "Topple.Room"

        /** Every room chunk entity is named with this prefix, so hits can be told apart from pieces. */
        const val NAME_PREFIX = "room_"

        /** A chunk this far, in metres, from where the room says it is, has to be moved back. */
        private const val MOVED = 0.01f

        /** The same for turning: one minus the cosine of half the angle, about one degree. */
        private const val TURNED = 4e-5f
    }
}
