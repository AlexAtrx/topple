package com.toppleroom.app.core

import kotlin.math.exp

/**
 * Keeps the control panel beside the player over time, by the rules of [PanelPlacement].
 *
 * At rest the panel does not move at all. It starts to move when the player's view would leave
 * it behind (a turn, a walk, a step back) or when something real comes between it and their
 * eyes. Then it glides to the best of its usual places beside them, and stops there. Only when
 * none of those places is clear does it come closer to the player's face instead.
 *
 * @param room what is in the way between two points of the room.
 */
class PanelFollower(private val room: RoomSight) {

    /** The panel's size at scale 1, as it was last laid out. */
    var size = PanelSize(0.512f, 0.12f)

    /** Where the panel belongs right now. Null until the first [step]. */
    var place: Vec3? = null
        private set

    /** The usual place it is resting at or gliding to. */
    var home: PanelHome = PanelPlacement.HOMES.first()
        private set

    /** The farthest it may float right now: less than usual only while nothing farther out is clear. */
    var reach = PanelPlacement.FARTHEST
        private set

    /** True while it is on its way to [home]. */
    var isReturning = false
        private set

    /** True while it is being held where it was put, for a test. */
    var isHeld = false
        private set

    private var sinceCheck = 0f
    private var clearFor = 0f

    /**
     * Moves time on by [deltaSeconds] for a player at [view].
     *
     * @return where the panel belongs now.
     */
    fun step(view: Viewpoint, deltaSeconds: Float): Vec3 {
        val before = place
        if (before == null) {
            home = PanelPlacement.bestHome(view, size, room) ?: home
            return PanelPlacement.placeOf(view, home, size).also { place = it }
        }
        if (isHeld) return before

        // The leash, every time: the panel starts to follow the moment the view would leave it.
        var next = PanelPlacement.follow(view, before, size, reach)
        if (next != before && !isReturning) headHome(view)

        sinceCheck += deltaSeconds
        if (sinceCheck >= CHECK_SECONDS) {
            keepClear(view, next, sinceCheck)
            sinceCheck = 0f
        }

        if (isReturning) {
            val target = PanelPlacement.follow(view, PanelPlacement.placeOf(view, home, size), size, reach)
            if ((target - next).length < ARRIVED) {
                next = target
                isReturning = false
            } else {
                next = Vec3.lerp(next, target, 1f - exp(-deltaSeconds / HOMING_SECONDS))
            }
        }
        place = next
        return next
    }

    /** Holds the panel at [at], whatever is in the way, until [release]. For tests. */
    fun hold(at: Vec3) {
        place = at
        isHeld = true
        isReturning = false
    }

    /** Lets a held panel look after itself again: it goes back to one of its usual places. */
    fun release() {
        isHeld = false
        isReturning = true
        reach = PanelPlacement.FARTHEST
    }

    /** Sets off for the best usual place there is. With none clear it stays on its leash where it is. */
    private fun headHome(view: Viewpoint) {
        val best = PanelPlacement.bestHome(view, size, room) ?: return
        home = best
        reach = PanelPlacement.FARTHEST
        isReturning = true
    }

    /**
     * Something real in front of the panel? Then it heads for a usual place that is clear, or
     * failing that comes closer on the line it is on. Once it has had to come closer, it waits
     * for a usual place to stay clear for a moment before going back out, so that it does not hop
     * in and out.
     */
    private fun keepClear(view: Viewpoint, at: Vec3, elapsed: Float) {
        val blocked = !PanelPlacement.isReachable(view, PanelPlacement.frameAt(view, at, size), 0f, room)
        if (blocked && !isReturning) {
            clearFor = 0f
            headHome(view)
            if (!isReturning) reach = PanelPlacement.reachToward(view, at, size, room)
        } else if (blocked) {
            // On its way somewhere and still covered: make sure where it is going is still clear.
            if (PanelPlacement.bestHome(view, size, room) != home) {
                isReturning = false
                headHome(view)
                if (!isReturning) reach = PanelPlacement.reachToward(view, at, size, room)
            }
        } else if (reach < PanelPlacement.FARTHEST) {
            clearFor = if (PanelPlacement.bestHome(view, size, room) != null) clearFor + elapsed else 0f
            if (clearFor >= ROOMIER_PATIENCE) {
                clearFor = 0f
                headHome(view)
            }
        }
    }

    private companion object {
        /** How often the way to the panel is checked for real things, in seconds. */
        const val CHECK_SECONDS = 0.15f

        /** How long a usual place must stay clear before a panel that came close goes back out, in seconds. */
        const val ROOMIER_PATIENCE = 0.6f

        /** How quickly it glides to its place: most of the way in about this long, in seconds. */
        const val HOMING_SECONDS = 0.3f

        /** Nearer than this to its place, in metres, it has arrived and stops. */
        const val ARRIVED = 0.01f
    }
}
