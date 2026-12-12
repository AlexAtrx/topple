package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.simulation.CollisionInfoDetailLevel
import com.pico.spatial.core.ecs.simulation.CollisionResponseMode
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.BoardPlace
import com.toppleroom.app.core.LevelSurface

/**
 * The board the game brings when the player keeps their room to themselves: a felt-topped board
 * floating in front of them, to build on as if it were a table.
 *
 * It takes pinches and holds dominoes the way the scanned room does (same collision layer, a
 * name that marks it as part of the room), so everything else works on it unchanged.
 */
internal class PlayBoard(private val parent: Entity) {
    /** Where the board is, or null while there is none. */
    var place: BoardPlace? = null
        private set

    private var entity: Entity? = null

    /** The board's top as a surface to build on, or null while there is none. */
    val surface: LevelSurface?
        get() = place?.surface()

    /** Puts the board at [at], or moves it there. */
    fun show(at: BoardPlace) {
        remove()
        runCatching {
                val board = Entity()
                board.setName("${RoomColliders.NAME_PREFIX}board")
                board.components.set(
                    TransformComponent(
                        Vector3(at.centre.x, at.centre.y - THICKNESS / 2f, at.centre.z),
                        EulerAngles(0f, at.yawDegrees, 0f),
                        Vector3(1f, 1f, 1f),
                    )
                )
                val wood =
                    PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                        setBaseColor(Color4(0.42f, 0.27f, 0.16f, 1f))
                        setRoughness(0.55f)
                        setMetallic(0f)
                    }
                val felt =
                    PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                        setBaseColor(Color4(0.08f, 0.25f, 0.24f, 1f))
                        setRoughness(0.95f)
                        setMetallic(0f)
                    }
                val frameMesh = MeshResource.createBox(Vector3(BoardPlace.WIDTH, THICKNESS, BoardPlace.DEPTH), 0.008f)
                board.addChild(ModelEntity(frameMesh, wood))
                // The felt is a thin slab inset from the rim, its top a hair above the frame's, so
                // that it shows; dominoes stand on the frame's collider and sink into it unseen.
                val feltMesh =
                    MeshResource.createBox(Vector3(BoardPlace.WIDTH - 2 * RIM, FELT, BoardPlace.DEPTH - 2 * RIM))
                val feltTop = ModelEntity(feltMesh, felt)
                feltTop.components[TransformComponent::class.java]?.setPosition(
                    Vector3(0f, THICKNESS / 2f - FELT / 2f + FELT_RAISE, 0f)
                )
                board.addChild(feltTop)
                frameMesh.close()
                feltMesh.close()
                wood.close()
                felt.close()

                val shape = ShapeResource.createBox(Vector3(BoardPlace.WIDTH, THICKNESS, BoardPlace.DEPTH))
                val surface = PhysicsMaterialResource(0.8f, 0.7f, 0.2f)
                // No RigidBodyComponent: a collider without one is static.
                board.components.set(
                    CollisionComponent(
                        listOf(shape),
                        surface,
                        CollisionResponseMode.COLLIDER_FULL,
                        Layers.ROOM_FILTER,
                        CollisionInfoDetailLevel.BRIEF,
                    )
                )
                // Interactable, so that a pinch on the board picks a spot, as on real furniture.
                board.components.set(InteractableComponent())
                shape.close()
                surface.close()
                parent.addChild(board)
                entity = board
                place = at
            }
            .onFailure { Log.e(TAG, "could not set up the board", it) }
    }

    fun remove() {
        entity?.destroy()
        entity = null
        place = null
    }

    private companion object {
        const val TAG = "Topple.Room"
        const val THICKNESS = 0.03f
        const val RIM = 0.035f
        const val FELT = 0.004f
        const val FELT_RAISE = 0.0006f
    }
}
