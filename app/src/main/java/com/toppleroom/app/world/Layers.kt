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

    /** Invisible level pads that dominoes stand on where the real surface is slightly uneven. */
    val PAD = CollisionGroup(1u shl 3)

    /** The bell the run is meant to reach. */
    val GOAL = CollisionGroup(1u shl 4)

    /** The chutes that take a run down from high furniture. Not part of the room: probes for the floor go through them. */
    val CHUTE = CollisionGroup(1u shl 5)

    /** What a ball's shadow falls on: the room, or the chute it is rolling down. */
    val UNDER_A_BALL = CollisionGroup((1u shl 1) or (1u shl 5))

    private val EVERYTHING = CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL)

    val ROOM_FILTER = CollisionFilter(ROOM, EVERYTHING)
    val PIECE_FILTER = CollisionFilter(PIECE, EVERYTHING)
    val PAD_FILTER = CollisionFilter(PAD, EVERYTHING)
    val GOAL_FILTER = CollisionFilter(GOAL, EVERYTHING)
    val CHUTE_FILTER = CollisionFilter(CHUTE, EVERYTHING)
}
