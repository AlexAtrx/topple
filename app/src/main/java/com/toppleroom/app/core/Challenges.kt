package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** What a recognised surface is, in the words a player would use. */
enum class SurfaceKind(val words: String) {
    FLOOR("the floor"),
    TABLE("the table"),
    BED("the bed"),
    SOFA("the sofa"),
    CHAIR("the chair"),
    CABINET("the cabinet"),
    LEDGE("the ledge");

    companion object {
        /** The kind for a label as the headset gives it, or null for things nothing can stand on. */
        fun of(label: String): SurfaceKind? =
            when (label) {
                "FLOOR" -> FLOOR
                "TABLE" -> TABLE
                "BED" -> BED
                "SOFA" -> SOFA
                "CHAIR" -> CHAIR
                "CABINET" -> CABINET
                "UNKNOWN" -> LEDGE
                else -> null
            }
    }
}

/** A level surface the headset recognised: what it is, and its corners in order around it. */
data class LevelSurface(val kind: SurfaceKind, val corners: List<Vec3>) {
    val centre: Vec3
        get() = corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } * (1f / corners.size)

    val height: Float
        get() = centre.y
}

/** What the scanned room is like straight below a point: how high the first thing is, and whether it is flat there. */
data class Ground(val height: Float, val flat: Boolean)

/** The scanned room, as the challenge maker asks about it. */
fun interface RoomProbe {
    /** Looks straight down at ([x], [z]) from [fromHeight]. Null when nothing was scanned there. */
    fun below(x: Float, z: Float, fromHeight: Float): Ground?

    /**
     * True when a domino facing [yawDegrees] could stand at ([x], [z]) on ground at [height]:
     * flat, at that height, and with nothing in the space the domino would take up. The game
     * answers this with the very test it uses when it stands dominoes; this default only looks
     * at the ground.
     */
    fun standsAt(x: Float, z: Float, height: Float, yawDegrees: Float): Boolean {
        val ground = below(x, z, height + 0.2f) ?: return false
        return ground.flat && abs(ground.height - height) <= 0.035f
    }

    /**
     * True when nothing real stands between [from] and [to] in a straight line. Looking down
     * cannot see a curtain or a chair leg; this can. This default sees nothing in the way.
     */
    fun isOpen(from: Vec3, to: Vec3): Boolean = true
}

/**
 * One challenge: the first domino stands at [start], and the run has to ring the bell at [bell].
 *
 * @property startOn what the start stands on.
 * @property bellOn what the bell stands on.
 */
data class Challenge(val start: Vec3, val startOn: SurfaceKind, val bell: Vec3, val bellOn: SurfaceKind) {
    /** The task in a few words, to finish a sentence that begins "Challenge 2: ...". */
    val title: String
        get() = if (startOn == bellOn) "along ${startOn.words}" else "from ${startOn.words} down to ${bellOn.words}"
}

/**
 * Makes challenges out of the player's own room: a start and a bell on surfaces the headset has
 * recognised, easiest first.
 *
 * The labels say what a surface is (the floor, a table, a bed); the scan says where it is really
 * flat and free. A place is only used when both agree: the scan must find a flat spot at the
 * height the recognised surface is at, with room around it. Dominoes can run along a surface and
 * fall off its edge to a lower one, but never climb, so the bell is always on the floor.
 */
object Challenges {
    /** How far apart the start and the bell of the first, easy challenge are, in metres. */
    const val SHORT_RUN = 1.2f

    /** The same for the second challenge. */
    const val LONG_RUN = 2.4f

    /**
     * Furniture higher than this above the floor is left out, in metres. Runs came through a
     * 19 cm drop off a bed frame and a 36 cm drop off a side table every time they were tried,
     * but only sometimes through the 53 cm drop off a sideboard: the falling domino tumbles too
     * far to be sure of knocking the ones on the floor.
     */
    const val HIGHEST_START = 0.45f

    /** How many challenges start on furniture, at most. */
    private const val FURNITURE_CHALLENGES = 3

    private const val STEP = 0.08f
    private const val SAME_HEIGHT = 0.035f
    private const val ROOM_AROUND = 0.07f
    private const val FROM_THE_EDGE = 0.12f

    /** How many steps to either side of a surface's edge are not expected to hold a domino. */
    private const val AT_THE_EDGE = 1

    /**
     * @param surfaces the level surfaces the headset recognised.
     * @param player where the player is; challenges are laid out in front of them where possible.
     * @param room the scan of the room.
     * @return the challenges, easiest first. Empty when not even the floor in front of the player
     *   is clear.
     */
    fun make(surfaces: List<LevelSurface>, player: Viewpoint, room: RoomProbe): List<Challenge> {
        val floor = floorHeight(surfaces, player, room) ?: return emptyList()
        val ahead = Vec3(player.forward.x, 0f, player.forward.z).normalized().let {
            if (it == Vec3.ZERO) Vec3(0f, 0f, -1f) else it
        }
        val made = ArrayList<Challenge>()
        alongTheFloor(player.position, ahead, floor, SHORT_RUN, room)?.let { made.add(it) }
        alongTheFloor(player.position, ahead, floor, LONG_RUN, room)?.let { made.add(it) }
        surfaces
            .filter { it.kind != SurfaceKind.FLOOR && it.height > floor + 0.1f && it.height < floor + HIGHEST_START }
            .sortedWith(compareBy({ it.height }, { it.centre.horizontalDistanceTo(player.position) }))
            .mapNotNull { downFrom(it, player.position, floor, room) }
            .take(FURNITURE_CHALLENGES)
            .forEach { made.add(it) }
        return made
    }

    /** How high the floor is: the recognised floor if there is one, else whatever is under the player. */
    private fun floorHeight(surfaces: List<LevelSurface>, player: Viewpoint, room: RoomProbe): Float? =
        surfaces.firstOrNull { it.kind == SurfaceKind.FLOOR }?.height
            ?: room.below(player.position.x, player.position.z, player.position.y)?.height

    /** A start in front of the player and a bell [length] metres from it, with clear floor between. */
    private fun alongTheFloor(from: Vec3, ahead: Vec3, floor: Float, length: Float, room: RoomProbe): Challenge? {
        for (distance in floatArrayOf(1.0f, 1.3f, 0.8f, 1.6f)) {
            for (bearing in floatArrayOf(-20f, 20f, 0f, -45f, 45f)) {
                val start = onFloor(from + turned(ahead, bearing) * distance, floor)
                if (!hasRoom(start, floor, room)) continue
                // Across the player's view first, so that they see the whole run from where they stand.
                for (heading in floatArrayOf(90f, -90f, 60f, -60f, 120f, -120f, 0f)) {
                    val bell = onFloor(start + turned(ahead, heading) * length, floor)
                    if (hasRoom(bell, floor, room) && isOpenFloor(start, bell, floor, room)) {
                        return Challenge(start, SurfaceKind.FLOOR, bell, SurfaceKind.FLOOR)
                    }
                }
            }
        }
        return null
    }

    /** A start on [surface] and a bell on the floor beside it, with nothing else in the way. */
    private fun downFrom(surface: LevelSurface, player: Vec3, floor: Float, room: RoomProbe): Challenge? {
        val centre = surface.centre
        val starts = placesOn(surface).filter { hasRoom(it, surface.height, room) }.sortedBy { it.horizontalDistanceTo(player) }
        for (start in starts) {
            // Off the nearest edge: away from the middle of the surface, or toward the player from it.
            val away = Vec3(start.x - centre.x, 0f, start.z - centre.z).normalized()
            val outward = if (away == Vec3.ZERO) Vec3(player.x - centre.x, 0f, player.z - centre.z).normalized() else away
            if (outward == Vec3.ZERO) continue
            for (distance in floatArrayOf(0.9f, 1.2f, 1.5f, 0.7f)) {
                for (bearing in floatArrayOf(0f, 30f, -30f, 60f, -60f)) {
                    val bell = onFloor(start + turned(outward, bearing) * distance, floor)
                    if (hasRoom(bell, floor, room) && leadsDown(start, bell, surface.height, floor, room)) {
                        return Challenge(start, surface.kind, bell, SurfaceKind.FLOOR)
                    }
                }
            }
        }
        return null
    }

    /** Places to try on a surface: its middle, then in from the middle of each edge and from each corner. */
    private fun placesOn(surface: LevelSurface): List<Vec3> {
        val centre = surface.centre
        val places = arrayListOf(centre)
        val corners = surface.corners
        for (i in corners.indices) {
            val corner = corners[i]
            val edge = Vec3.lerp(corner, corners[(i + 1) % corners.size], 0.5f)
            for (point in listOf(edge, corner)) {
                val inward = Vec3(centre.x - point.x, 0f, centre.z - point.z)
                if (inward.length > FROM_THE_EDGE * 2f) places.add(point + inward.normalized() * FROM_THE_EDGE)
            }
        }
        return places.map { Vec3(it.x, surface.height, it.z) }
    }

    /** True when the scan finds flat ground at [height] at [at] and a little way to every side of it. */
    private fun hasRoom(at: Vec3, height: Float, room: RoomProbe): Boolean {
        val spots = listOf(0f to 0f, ROOM_AROUND to 0f, -ROOM_AROUND to 0f, 0f to ROOM_AROUND, 0f to -ROOM_AROUND)
        return spots.all { (dx, dz) ->
            val ground = room.below(at.x + dx, at.z + dz, height + 0.2f)
            ground != null && ground.flat && abs(ground.height - height) <= SAME_HEIGHT
        } && room.standsAt(at.x, at.z, height, 0f) && room.standsAt(at.x, at.z, height, 90f)
    }

    /** True when dominoes could stand all along the straight way from [from] to [to] on the floor. */
    private fun isOpenFloor(from: Vec3, to: Vec3, floor: Float, room: RoomProbe): Boolean {
        val heading = DominoPath.headingDegrees(from, to)
        return isOpenLane(from, to, room) && along(from, to).all { room.standsAt(it.x, it.z, floor, heading) }
    }

    /**
     * True when the straight way from [from], on a surface at [top], to [to] on the floor runs
     * over that surface, drops off its edge once, and is floor from there on, with room for
     * dominoes all along except right at the edge: no other furniture in between.
     */
    private fun leadsDown(from: Vec3, to: Vec3, top: Float, floor: Float, room: RoomProbe): Boolean {
        val heading = DominoPath.headingDegrees(from, to)
        val points = along(from, to)
        // Where along the way the ground is the top (true), the floor (false), or something else.
        val onTop =
            points.map { point ->
                val ground = room.below(point.x, point.z, top + 0.2f) ?: return false
                when {
                    abs(ground.height - top) <= SAME_HEIGHT -> true
                    abs(ground.height - floor) <= SAME_HEIGHT -> false
                    else -> return false
                }
            }
        val edge = onTop.indexOf(false)
        if (edge <= 0 || onTop.drop(edge).any { it }) return false // never comes down, or goes back up
        // Nothing may hang or stand in the air the run passes through: level out over the edge
        // at the height of the top, and along the floor from under the edge to the bell.
        val overTheEdge = Vec3(to.x, top, to.z)
        val underTheEdge = points[minOf(edge + AT_THE_EDGE, points.lastIndex)]
        if (!isOpenLane(from, overTheEdge, room)) return false
        if (!isOpenLane(Vec3(underTheEdge.x, floor, underTheEdge.z), to, room)) return false
        return points.indices.all { i ->
            when {
                i < edge - AT_THE_EDGE -> room.standsAt(points[i].x, points[i].z, top, heading)
                i > edge + AT_THE_EDGE -> room.standsAt(points[i].x, points[i].z, floor, heading)
                else -> true // at the edge itself nothing stands; the run falls across it
            }
        }
    }

    /** Points every few centimetres on the straight line from [from] to [to], ends included. */
    private fun along(from: Vec3, to: Vec3): List<Vec3> {
        val steps = maxOf(1, (from.horizontalDistanceTo(to) / STEP).toInt())
        return (0..steps).map { Vec3.lerp(from, to, it.toFloat() / steps) }
    }

    private fun onFloor(point: Vec3, floor: Float) = Vec3(point.x, floor, point.z)

    /**
     * True when nothing real stands in the lane a run of dominoes takes up between [from] and
     * [to]: checked at the height of their middles, along the centre and along both sides.
     */
    private fun isOpenLane(from: Vec3, to: Vec3, room: RoomProbe): Boolean {
        val way = Vec3(to.x - from.x, 0f, to.z - from.z).normalized()
        val aside = Vec3(-way.z, 0f, way.x) * (DominoSpec.WIDTH / 2f + 0.01f)
        return listOf(Vec3.ZERO, aside, aside * -1f).all { room.isOpen(raised(from + it), raised(to + it)) }
    }

    /** [point] lifted to the middle of a domino standing there. */
    private fun raised(point: Vec3) = Vec3(point.x, point.y + DominoSpec.HEIGHT / 2f, point.z)

    /** [direction], a level unit vector, turned [degrees] to the right. */
    private fun turned(direction: Vec3, degrees: Float): Vec3 {
        val angle = Math.toRadians(degrees.toDouble())
        val c = cos(angle).toFloat()
        val s = sin(angle).toFloat()
        // To the right of a level direction (x, z) is (-z, x).
        return Vec3(direction.x * c - direction.z * s, 0f, direction.z * c + direction.x * s)
    }
}
