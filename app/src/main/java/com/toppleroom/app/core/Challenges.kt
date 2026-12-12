package com.toppleroom.app.core

import kotlin.math.abs
import kotlin.math.ceil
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
    LEDGE("the ledge"),

    /** The board the game brings when the player keeps their room to themselves. */
    BOARD("the board");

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

/**
 * A level surface the headset recognised: what it is, and its corners in order around it.
 *
 * @property id the headset's own name for it, to find the same surface again later.
 */
data class LevelSurface(val kind: SurfaceKind, val corners: List<Vec3>, val id: String = "") {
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
        val ground = below(x, z, height + Challenges.CLEAR_ABOVE) ?: return false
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
 * @property via the corners of one way that works, when the straight way does not. The player is
 *   not shown these; they are how the maker knows the challenge can be done.
 * @property surfaces the recognised surfaces it uses, by their ids, to light them up.
 * @property chute how much of the way, in metres, a chute takes down from the furniture to the
 *   floor; 0 when the run needs none. No dominoes stand there.
 */
data class Challenge(
    val start: Vec3,
    val startOn: SurfaceKind,
    val bell: Vec3,
    val bellOn: SurfaceKind,
    val via: List<Vec3> = emptyList(),
    val surfaces: List<String> = emptyList(),
    val chute: Float = 0f,
) {
    /** The task in a few words, to finish a sentence that begins "Challenge 2: ...". */
    val title: String
        get() =
            when {
                startOn != bellOn -> "from ${startOn.words} down to ${bellOn.words}"
                via.isNotEmpty() -> "around the corner on ${startOn.words}"
                else -> "along ${startOn.words}"
            }

    /** True when the run drops off one surface onto another on its way to the bell. */
    val dropsDown: Boolean
        get() = startOn != bellOn

    /** How long the shortest run that works is, measured along the ground, in metres. */
    val length: Float
        get() = (listOf(start) + via + bell).zipWithNext { a, b -> a.horizontalDistanceTo(b) }.sum()
}

/**
 * How well a challenge was done, in stars.
 *
 * One star for ringing the bell. A second for a tidy run, with no domino left standing where it
 * was put. A third for a showy one: half as many dominoes again as the shortest run needs, which
 * means curves and detours rather than the straight way.
 */
object Stars {
    const val MOST = 3

    /** How many dominoes the run has to take with it for the third star of [challenge]. */
    fun showy(challenge: Challenge, spacing: Float = DominoSpec.SPACING): Int =
        ceil((challenge.length - challenge.chute) / spacing * SHOWY).toInt()

    /**
     * @param rang true when the bell rang.
     * @param untouched how many dominoes the run never got to.
     * @param reached how many it did get to.
     * @param showy how many it must get to for the third star.
     */
    fun earned(rang: Boolean, untouched: Int, reached: Int, showy: Int): Int =
        when {
            !rang -> 0
            untouched > 0 -> 1
            reached < showy -> 2
            else -> MOST
        }

    private const val SHOWY = 1.5f
}

/**
 * Makes challenges out of the player's own room: a start and a bell on surfaces the headset has
 * recognised, easiest first.
 *
 * The labels say what a surface is (the floor, a table, a bed); the scan says where it is really
 * flat and free. A place is only used when both agree: the scan must find a flat spot at the
 * height the recognised surface is at, with room around it. Dominoes can run along a surface and
 * fall off its edge to a lower one, but never climb, so the bell is always on the floor. Off
 * higher furniture the run goes on down a chute, which the game builds where the line drops.
 */
object Challenges {
    /** How far apart the start and the bell of the first, easy challenge are, in metres. */
    const val SHORT_RUN = 1.2f

    /** The same for the second challenge. */
    const val LONG_RUN = 2.4f

    /** Off furniture this much higher than the floor, or more, the run goes down a chute: see [Slide.FROM]. */
    const val CHUTE_FROM = Slide.FROM

    /**
     * How far the line runs along the top before the pusher, at least, in metres: a domino or
     * two besides the start, so the player builds something up there.
     */
    private const val CHUTE_RUN_UP = 0.1f

    /** How far beyond the catcher a chute challenge's bell stands, in metres, in the order tried. */
    private val AFTER_THE_CHUTE = floatArrayOf(0.45f, 0.65f, 0.3f)

    /** How far from a start the edge of its top is looked for, and in what steps, in metres. */
    private const val EDGE_SEARCH = 1.5f
    private const val EDGE_STEP = 0.01f

    /**
     * How far above a place the room is looked down from, in metres, to be sure the place is not
     * inside or underneath something. Looking down from just above the ground would start inside
     * a sofa and see only the floor under it.
     */
    const val CLEAR_ABOVE = 1.0f

    /** How many challenges start on furniture, at most. */
    private const val FURNITURE_CHALLENGES = 3

    /** How many challenges run along the top of a piece of furniture, at most, and how long they are. */
    private const val TOP_CHALLENGES = 2
    private const val TOP_RUN = 0.6f

    /**
     * A top the player cannot look down on is no place to build: it has to be at least this far
     * below the eyes, in metres.
     */
    private const val LOOK_DOWN_ON = 0.35f

    /**
     * What a run can go along the top of. Not a bed, a sofa or a chair: the scan may call a
     * mattress or a cushion flat, but nobody stands dominoes on a duvet.
     */
    private val FIRM_TOPS = setOf(SurfaceKind.TABLE, SurfaceKind.CABINET, SurfaceKind.LEDGE)

    /** How far from the player, in metres, a run along a top may start: further than this is no longer at hand. */
    private const val TOP_WITHIN = 3.0f

    /** The runs offered on the board, shortest first, in metres. */
    private val BOARD_RUNS = floatArrayOf(0.45f, 0.7f)

    /** Which ways a run is laid, in degrees to the right of straight ahead: across the view first. */
    private val ACROSS_FIRST = floatArrayOf(90f, -90f, 60f, 120f, -60f, -120f, 0f, 180f, 30f, -30f, 150f, -150f)
    private val SLANTING_FIRST = floatArrayOf(60f, 120f, -60f, -120f, 90f, -90f, 30f, 150f, -30f, -150f)

    private const val STEP = 0.08f
    private const val SAME_HEIGHT = 0.035f
    private const val ROOM_AROUND = 0.07f
    private const val FROM_THE_EDGE = 0.12f

    /** How many steps to either side of a surface's edge are not expected to hold a domino. */
    private const val AT_THE_EDGE = 1

    /** How far from the centre of the player's view a start or a bell may be, as a tangent (about 33 degrees). */
    private const val IN_VIEW = 0.65f

    /** How high above a start or a bell the player has to be able to see, in metres: about the bell's top. */
    private const val SIGHT_ABOVE = 0.06f

    /** The cosine of the sharpest turn a corner may ask for: a little past a right angle. */
    private const val SHARPEST_TURN = -0.35f

    /** How far inside a corner the rounded line passes, in metres. */
    private const val CUT_INSIDE = 0.12f

    /**
     * @param surfaces the level surfaces the headset recognised.
     * @param player where the player is; challenges are laid out in front of them where possible.
     * @param room the scan of the room.
     * @return the challenges, easiest first. Empty when not even the floor in front of the player
     *   is clear.
     */
    fun make(surfaces: List<LevelSurface>, player: Viewpoint, room: RoomProbe): List<Challenge> {
        val floor = floorHeight(surfaces, player, room) ?: return emptyList()
        val ahead = player.levelAhead
        val floorId = surfaces.firstOrNull { it.kind == SurfaceKind.FLOOR }?.id.orEmpty()
        val made = ArrayList<Challenge>()
        // Each kind is looked for twice: first with its start and its bell both in the player's
        // view, so that they see the whole task at once, and only then anywhere at all.
        val seen: (Vec3) -> Boolean = { isInView(player, it, room) }
        val anywhere: (Vec3) -> Boolean = { true }
        fun firstOf(find: ((Vec3) -> Boolean) -> Challenge?) = find(seen) ?: find(anywhere)
        firstOf { alongTheFloor(player.position, ahead, floor, SHORT_RUN, room, it) }?.let { made.add(it) }
        firstOf { alongTheFloor(player.position, ahead, floor, LONG_RUN, room, it) }?.let { made.add(it) }
        firstOf { aroundACorner(player.position, ahead, floor, room, it) }?.let { made.add(it) }
        // Off furniture down to the floor: by falling dominoes where the drop is small, down a
        // chute where it is bigger. Lower furniture first.
        surfaces
            .filter { it.kind != SurfaceKind.FLOOR && it.height > floor + 0.1f && it.height <= floor + Slide.MOST }
            .filter { it.height < player.position.y - LOOK_DOWN_ON }
            .sortedWith(compareBy({ it.height }, { it.centre.horizontalDistanceTo(player.position) }))
            .mapNotNull {
                when {
                    it.height <= floor + CHUTE_FROM -> downFrom(it, player.position, floor, room)
                    it.kind in FIRM_TOPS -> firstOf { wanted -> downAChute(it, player.position, floor, room, wanted) }
                    else -> null
                }
            }
            .take(FURNITURE_CHALLENGES)
            .forEach { made.add(it) }
        // Along the top of furniture, the start and the bell both up there. Nothing falls, so any
        // height will do that the player can look down on.
        surfaces
            .filter { it.kind in FIRM_TOPS && it.height > floor + 0.1f && it.height < player.position.y - LOOK_DOWN_ON }
            .sortedBy { it.centre.horizontalDistanceTo(player.position) }
            .mapNotNull { top -> firstOf { alongTheTop(top, player, room, TOP_RUN, ACROSS_FIRST, it) } }
            .filter { it.start.horizontalDistanceTo(player.position) <= TOP_WITHIN }
            .take(TOP_CHALLENGES)
            .forEach { made.add(it) }
        // Say which recognised surface the floor is for every run that ends there, where known.
        return made.map { challenge ->
            if (challenge.bellOn != SurfaceKind.FLOOR) challenge
            else challenge.copy(surfaces = (challenge.surfaces + floorId).filter { it.isNotEmpty() }.distinct())
        }
    }

    /**
     * Challenges on the board the game brings when the player keeps their room to themselves:
     * the start and the bell both on it, a short run across the player's view, then a longer
     * slanting one.
     *
     * @param board the board's top.
     * @param player where the player is.
     * @param room the board as the challenge maker asks about it.
     */
    fun onBoard(board: LevelSurface, player: Viewpoint, room: RoomProbe): List<Challenge> {
        val seen: (Vec3) -> Boolean = { isInView(player, it, room) }
        val anywhere: (Vec3) -> Boolean = { true }
        return BOARD_RUNS.toList().mapIndexedNotNull { i, length ->
            val headings = if (i == 0) ACROSS_FIRST else SLANTING_FIRST
            alongTheTop(board, player, room, length, headings, seen) ?: alongTheTop(board, player, room, length, headings, anywhere)
        }
    }

    /**
     * A straight run [length] metres long with its start and its bell both on [surface], laid in
     * the first of [headings] that fits, nearest the middle of the surface first.
     */
    private fun alongTheTop(
        surface: LevelSurface,
        player: Viewpoint,
        room: RoomProbe,
        length: Float,
        headings: FloatArray,
        wanted: (Vec3) -> Boolean,
    ): Challenge? {
        val ahead = player.levelAhead
        for (middle in placesOn(surface)) {
            for (heading in headings) {
                val way = turned(ahead, heading)
                val start = middle - way * (length / 2f)
                val bell = middle + way * (length / 2f)
                if (!wanted(start) || !wanted(bell)) continue
                if (!hasRoom(start, surface.height, room) || !hasRoom(bell, surface.height, room)) continue
                if (isOpenAt(start, bell, surface.height, room)) {
                    return Challenge(start, surface.kind, bell, surface.kind, surfaces = listOf(surface.id).filter { it.isNotEmpty() })
                }
            }
        }
        return null
    }

    /**
     * True when [point] is comfortably inside what the player sees from where they stand, and
     * nothing real hides it from them: real furniture hides the pieces behind it.
     */
    private fun isInView(player: Viewpoint, point: Vec3, room: RoomProbe): Boolean {
        val seen = player.sees(point) ?: return false
        if (abs(seen.right) > IN_VIEW || abs(seen.up) > IN_VIEW) return false
        return room.isOpen(player.position, Vec3(point.x, point.y + SIGHT_ABOVE, point.z))
    }

    /** How high the floor is: the recognised floor if there is one, else whatever is under the player. */
    private fun floorHeight(surfaces: List<LevelSurface>, player: Viewpoint, room: RoomProbe): Float? =
        surfaces.firstOrNull { it.kind == SurfaceKind.FLOOR }?.height
            ?: room.below(player.position.x, player.position.z, player.position.y)?.height

    /** A start in front of the player and a bell [length] metres from it, with clear floor between. */
    private fun alongTheFloor(
        from: Vec3,
        ahead: Vec3,
        floor: Float,
        length: Float,
        room: RoomProbe,
        wanted: (Vec3) -> Boolean,
    ): Challenge? {
        for (distance in floatArrayOf(1.0f, 1.3f, 0.8f, 1.6f, 2.0f)) {
            for (bearing in floatArrayOf(-20f, 20f, 0f, -45f, 45f)) {
                val start = onFloor(from + turned(ahead, bearing) * distance, floor)
                if (!wanted(start) || !hasRoom(start, floor, room)) continue
                // Across the player's view first, so that they see the whole run from where they stand.
                for (heading in floatArrayOf(90f, -90f, 60f, -60f, 120f, -120f, 0f, 30f, -30f)) {
                    val bell = onFloor(start + turned(ahead, heading) * length, floor)
                    if (wanted(bell) && hasRoom(bell, floor, room) && isOpenFloor(start, bell, floor, room)) {
                        return Challenge(start, SurfaceKind.FLOOR, bell, SurfaceKind.FLOOR)
                    }
                }
            }
        }
        return null
    }

    /**
     * A start and a bell on the floor with something between them, and a corner to go round it
     * by: the straight way is blocked, both legs of the way round are open.
     */
    private fun aroundACorner(
        from: Vec3,
        ahead: Vec3,
        floor: Float,
        room: RoomProbe,
        wanted: (Vec3) -> Boolean,
    ): Challenge? {
        for (distance in floatArrayOf(1.0f, 1.4f, 0.8f, 1.8f)) {
            for (bearing in floatArrayOf(-30f, 30f, 0f, -55f, 55f)) {
                val start = onFloor(from + turned(ahead, bearing) * distance, floor)
                if (!wanted(start) || !hasRoom(start, floor, room)) continue
                for (reach in floatArrayOf(2.0f, 2.6f, 1.6f)) {
                    for (heading in floatArrayOf(0f, 35f, -35f, 70f, -70f, 105f, -105f)) {
                        val bell = onFloor(start + turned(ahead, heading) * reach, floor)
                        if (!wanted(bell) || !hasRoom(bell, floor, room) || isOpenFloor(start, bell, floor, room)) continue
                        val corner = cornerBetween(start, bell, floor, room) ?: continue
                        return Challenge(start, SurfaceKind.FLOOR, bell, SurfaceKind.FLOOR, via = listOf(corner))
                    }
                }
            }
        }
        return null
    }

    /** A place to one side of the straight way from [start] to [bell] from which both can be reached. */
    private fun cornerBetween(start: Vec3, bell: Vec3, floor: Float, room: RoomProbe): Vec3? {
        val way = Vec3(bell.x - start.x, 0f, bell.z - start.z).normalized()
        for (side in floatArrayOf(90f, -90f)) {
            for (out in floatArrayOf(0.7f, 1.0f, 1.3f, 1.6f)) {
                for (share in floatArrayOf(0.5f, 0.3f, 0.7f)) {
                    val corner = onFloor(Vec3.lerp(start, bell, share) + turned(way, side) * out, floor)
                    val arriving = (corner - start).normalized()
                    val leaving = (bell - corner).normalized()
                    if (arriving.dot(leaving) < SHARPEST_TURN) continue
                    // The line is rounded at the corner, which pulls it inward a little: there
                    // must be room there too.
                    val inside = corner + (leaving - arriving).normalized() * CUT_INSIDE
                    val open =
                        hasRoom(corner, floor, room) &&
                            hasRoom(inside, floor, room) &&
                            isOpenFloor(start, corner, floor, room) &&
                            isOpenFloor(corner, bell, floor, room)
                    if (open) return corner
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
                        return Challenge(start, surface.kind, bell, SurfaceKind.FLOOR, surfaces = listOf(surface.id))
                    }
                }
            }
        }
        return null
    }

    /**
     * A run along the top of [surface], too high for falling dominoes, over its edge and down a
     * chute to a bell on the floor beyond: the line from the start to the bell is straight, and
     * the game puts the chute in where it drops.
     */
    private fun downAChute(surface: LevelSurface, player: Vec3, floor: Float, room: RoomProbe, wanted: (Vec3) -> Boolean): Challenge? {
        val centre = surface.centre
        val starts = placesOn(surface).filter { hasRoom(it, surface.height, room) }.sortedBy { it.horizontalDistanceTo(player) }
        for (start in starts) {
            if (!wanted(start)) continue
            // Off the nearest edge: away from the middle of the surface, or toward the player from it.
            val away = Vec3(start.x - centre.x, 0f, start.z - centre.z).normalized()
            val outward = if (away == Vec3.ZERO) Vec3(player.x - centre.x, 0f, player.z - centre.z).normalized() else away
            if (outward == Vec3.ZERO) continue
            for (bearing in floatArrayOf(0f, 30f, -30f, 60f, -60f, 90f, -90f)) {
                val way = turned(outward, bearing)
                val edge = edgeOf(start, way, surface.height, room) ?: continue
                val slide = Slide(edge, way, surface.height, floor)
                val pusher = slide.at(slide.pusherAlong, surface.height)
                if (start.horizontalDistanceTo(pusher) < CHUTE_RUN_UP) continue
                if (!Slides.fits(slide, room) || !isOpenAt(start, pusher, surface.height, room)) continue
                val catcher = slide.at(slide.catcherAlong, floor)
                for (beyond in AFTER_THE_CHUTE) {
                    val bell = slide.at(slide.catcherAlong + beyond, floor)
                    if (!wanted(bell) || !hasRoom(bell, floor, room) || !isOpenFloor(catcher, bell, floor, room)) continue
                    return Challenge(
                        start,
                        surface.kind,
                        bell,
                        SurfaceKind.FLOOR,
                        surfaces = listOf(surface.id).filter { it.isNotEmpty() },
                        chute = slide.catcherAlong - slide.pusherAlong,
                    )
                }
            }
        }
        return null
    }

    /** Where the top at [height] ends going from [from] along [way], or null when it goes on past arm's reach. */
    private fun edgeOf(from: Vec3, way: Vec3, height: Float, room: RoomProbe): Vec3? {
        var along = 0f
        while (along < EDGE_SEARCH) {
            val next = from + way * (along + EDGE_STEP)
            val ground = room.below(next.x, next.z, height + 0.2f)
            if (ground == null || abs(ground.height - height) > SAME_HEIGHT) return Vec3(from.x + way.x * along, height, from.z + way.z * along)
            along += EDGE_STEP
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
            val ground = room.below(at.x + dx, at.z + dz, height + CLEAR_ABOVE)
            ground != null && ground.flat && abs(ground.height - height) <= SAME_HEIGHT
        } && room.standsAt(at.x, at.z, height, 0f) && room.standsAt(at.x, at.z, height, 90f)
    }

    /** True when dominoes could stand all along the straight way from [from] to [to] on the floor. */
    private fun isOpenFloor(from: Vec3, to: Vec3, floor: Float, room: RoomProbe): Boolean = isOpenAt(from, to, floor, room)

    /** True when dominoes could stand all along the straight way from [from] to [to] on ground at [height]. */
    private fun isOpenAt(from: Vec3, to: Vec3, height: Float, room: RoomProbe): Boolean {
        val heading = DominoPath.headingDegrees(from, to)
        return isOpenLane(from, to, room) && along(from, to).all { room.standsAt(it.x, it.z, height, heading) }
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
