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
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.mesh.MeshTrackingManager
import java.util.UUID

/**
 * Turns the headset's scan of the room into invisible static colliders, so pieces can stand on
 * and fall across the user's real furniture.
 *
 * Each scanned chunk becomes one child of [parent]. Chunks the system re-reports unchanged are
 * left alone: rebuilding a collider under standing dominoes would knock them over.
 */
class RoomColliders(private val parent: Entity) {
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
                if (
                    existing != null &&
                        existing.vertexCount == vertexCount &&
                        existing.triangleCount == triangleCount
                ) {
                    return@subscribeAnchorUpdate
                }
                runCatching {
                        existing?.entity?.destroy()
                        val mesh = MeshResource.loadFromMeshAnchor(id)
                        val entity = Entity()
                        entity.setName("$NAME_PREFIX$id")
                        val position = parent.convertPositionFrom(anchor.transform.position, null)
                        val rotation =
                            parent.convertRotationFrom(anchor.transform.rotation.toQuat(), null)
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
                        if (wireframe) showWireframe(entity, mesh)
                        parent.addChild(entity)
                        chunks[id] = Chunk(entity, vertexCount, triangleCount)
                        revision++
                        shape.close()
                        surface.close()
                        if (!wireframe) mesh.close()
                    }
                    .onFailure { Log.e(TAG, "could not build a collider for room chunk $id", it) }
            }
        runCatching { MeshTrackingManager.start() }
            .onFailure { Log.e(TAG, "room mesh tracking did not start", it) }
    }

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
    }
}
