package com.toppleroom.app.world

import com.pico.spatial.core.ecs.simulation.CollisionFilter
import com.pico.spatial.core.ecs.simulation.CollisionGroup

/**
 * Collision layers. Everything collides with everything; the layers exist so that a ray can ask
 * for the room alone, for example to find the furniture under a spot without hitting the
 * dominoes already standing there.
 */
internal object Layers {
    val ROOM = CollisionGroup(1u shl 1)
    val PIECE = CollisionGroup(1u shl 2)
    private val EVERYTHING = CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL)

    val ROOM_FILTER = CollisionFilter(ROOM, EVERYTHING)
    val PIECE_FILTER = CollisionFilter(PIECE, EVERYTHING)
}
