package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.PhysicsVelocityComponent
import com.pico.spatial.core.ecs.PhysicsWorldComponent
import com.pico.spatial.core.ecs.RigidBodyComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.Directivity
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.event.CollisionEvents
import com.pico.spatial.core.ecs.event.SceneEvents
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.simulation.CollisionCastHitMode
import com.pico.spatial.core.ecs.simulation.CollisionInfoDetailLevel
import com.pico.spatial.core.ecs.simulation.CollisionResponseMode
import com.pico.spatial.core.ecs.simulation.MassProperties
import com.pico.spatial.core.ecs.simulation.RigidBodyMode
import com.pico.spatial.core.ecs.simulation.SimulationClock
import com.pico.spatial.core.ecs.simulation.SolverIterations
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.BoardPlace
import com.toppleroom.app.core.Challenge
import com.toppleroom.app.core.Challenges
import com.toppleroom.app.core.DominoDrop
import com.toppleroom.app.core.DominoPath
import com.toppleroom.app.core.DominoPose
import com.toppleroom.app.core.DominoSpec
import com.toppleroom.app.core.Ground
import com.toppleroom.app.core.LevelSurface
import com.toppleroom.app.core.Palette
import com.toppleroom.app.core.Rgb
import com.toppleroom.app.core.RoomProbe
import com.toppleroom.app.core.RunPlan
import com.toppleroom.app.core.ShadowPatch
import com.toppleroom.app.core.Slides
import com.toppleroom.app.core.Stars
import com.toppleroom.app.core.SurfaceKind
import com.toppleroom.app.core.Vec3
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.PI
import kotlin.math.sin

/** What the run is doing right now. */
enum class RunPhase {
    /** No dominoes are standing yet. */
    EMPTY,
    /** Pieces are standing and waiting. */
    READY,
    /** The chain reaction is in progress. */
    RUNNING,
    /** Motion has stopped. */
    SETTLED,
}

/** A point on a real surface found by looking straight down. */
data class SurfaceHit(val point: Vec3, val normal: Vec3)

/**
 * Where one domino stands.
 *
 * @property padded true when the surface under the footprint is slightly uneven, so the domino
 *   gets an invisible level pad to stand on.
 */
internal data class Footing(val pose: DominoPose, val padded: Boolean)

/**
 * Owns everything physical: the scanned room, the pieces and the simulation settings.
 *
 * The room colliders and the pieces sit under one [root] that carries the physics world, because
 * bodies only collide when they share a physics world.
 */
class ToppleWorld {
    val root: Entity = Entity().apply { setName("ToppleRoot") }
    private val roomRoot = Entity().apply { setName("Room") }
    private val piecesRoot = Entity().apply { setName("Pieces") }
    private val markersRoot = Entity().apply { setName("Markers") }

    /** Lets real furniture hide the pieces behind it. */
    val look = RoomLook()
    val room = RoomColliders(roomRoot, look)

    /** Soft shadows under the pieces. */
    private val shadows = ContactShadows(markersRoot)

    /** The chutes that take the line down from high furniture, and their balls. */
    private val chutes = Chutes(piecesRoot, shadows)

    /** How many chutes the line goes down. */
    val chuteCount: Int
        get() = chutes.count

    /** Why the line drops off furniture somewhere without a chute to take it down, or null when it does not. */
    var chuteRefused: Slides.Why? = null
        private set
    internal val surfaces = RoomSurfaces(root)

    /** The board the game brings when the player keeps their room to themselves. */
    private val board = PlayBoard(roomRoot)

    /** Dots on the ground showing where the first challenge's dominoes go, until there are some. */
    private val guide = GuideTrail(markersRoot)
    private var guided = false

    private val plan = RunPlan()

    /** Where dominoes are meant to go for the current plan, in order along the line. */
    private var drops: List<DominoDrop> = emptyList()

    /**
     * How the domino for each of the first [drops] stands, worked out when it was first stood
     * up; null for a drop with no good place. Kept through Reset, so a line stands up again
     * without testing every place again.
     */
    private val fitted = ArrayList<Footing?>()

    /** How many of the [drops] have been dealt with: their dominoes stand, or they have none. */
    private var dealt = 0

    /** Where the bell stood when [fitted] was worked out: dominoes keep clear of it. */
    private var fittedAroundBell: Vec3? = null

    /**
     * The domino bodies, the footing each was stood up on, its pad if it needed one, and how it
     * looks. They are stood up a few at a time, from the start of the line on (see
     * [standUpSome]), so a long line rises along its length instead of stalling one frame.
     */
    private val dominoes = ArrayList<Entity>()
    private val standing = ArrayList<Footing>()
    private val pads = ArrayList<Entity?>()
    private val faces = ArrayList<Face>()

    /**
     * What is seen of a domino: its visible box, a child of the body so it can grow up from the
     * ground without the body changing size, and its shadow.
     */
    private class Face(val model: Entity, val shadow: ContactShadows.Shadow, val drop: Int) {
        /** How far the domino has risen since it was stood up, from 0 to 1. */
        var grown = 0f

        /** The body's position and rotation, and [grown], when the shadow was last laid; NaN for never. */
        val shadowFor = FloatArray(8) { Float.NaN }

        /**
         * True, and noted, when the body is not where the shadow was last laid for it (by more
         * than [SHADOW_STILL]), or the domino has risen since.
         */
        fun moved(x: Float, y: Float, z: Float, qx: Float, qy: Float, qz: Float, qw: Float): Boolean {
            now[0] = x
            now[1] = y
            now[2] = z
            now[3] = qx
            now[4] = qy
            now[5] = qz
            now[6] = qw
            now[7] = grown
            // Written so that NaN, never laid, counts as moved.
            if (now.indices.all { kotlin.math.abs(now[it] - shadowFor[it]) < SHADOW_STILL }) return false
            now.copyInto(shadowFor)
            return true
        }

        private val now = FloatArray(8)
    }

    /** False hides every shadow, to compare. */
    private var shadowsShown = true

    /** When the current lot of dominoes began to be stood up, and how much of that was work. */
    private var standingStarted = 0L
    private var standingWork = 0L
    private var standingFrames = 0
    private var bellShadow: ContactShadows.Shadow? = null
    private var bellPatch: ShadowPatch? = null

    // Shared by every domino; creating these per piece made each pinch stall for most of a second.
    private var dominoMesh: MeshResource? = null
    private val dominoMaterials = HashMap<Int, PhysicallyBasedMaterial>()
    private var dominoMass: MassProperties? = null

    /** A domino-sized shape used to test-fit a place before standing a domino there. */
    private var fitProbe: ShapeResource? = null
    private val markers = ArrayList<Entity>()
    private val preview = ArrayList<Entity>()
    private var updates: Cancellable? = null
    private var hits: Cancellable? = null
    private val clacks = ClackSounds(markersRoot)
    private val celebration = Celebration(markersRoot)

    /** Recognised surfaces lit up for a moment, to show the player which ones a challenge means. */
    private class Glow(val sheet: Entity, val material: PhysicallyBasedMaterial, val tint: Rgb, val peak: Float, var age: Float = 0f) {
        /** Removes it. Its material was kept open to fade it, so it is closed here by hand. */
        fun putOut() {
            sheet.destroy()
            runCatching { material.close() }
        }
    }

    private val glows = ArrayList<Glow>()

    /** The dominoes this run has got to so far: pushed, knocked by another, or the one that struck the bell. */
    private val reached = HashSet<String>()
    private var clacksAtGo = 0

    /**
     * Where the last run came to a halt before reaching the end of the line: the place of the
     * first domino left standing. Null when it ran to the end, or has not run yet.
     */
    var stoppedAt: Vec3? = null
        private set
    private val stopMarker = ArrayList<Entity>()

    /** The bell the run is meant to reach, where it stands, and what listens for it being hit. */
    private var bell: Entity? = null
    private var bellAt: Vec3? = null
    private var bellHits: Cancellable? = null
    private var bellSound: AudioResource? = null
    private var bellRing: AudioPlayerController? = null
    private var bellSwell = 0f

    /** True when the player has placed a bell. */
    val hasBell: Boolean
        get() = bellAt != null

    /** True while the game's own board stands in for the room. */
    val hasBoard: Boolean
        get() = board.place != null

    /** The board's top, or null while there is no board. */
    val boardSurface: LevelSurface?
        get() = board.surface

    /** True when there is something to build on: the scanned room, or the board. */
    val hasGround: Boolean
        get() = room.chunkCount > 0 || hasBoard

    /**
     * True when the line as built runs right up to the bell: one of its dominoes stands close
     * to it and faces it, so falling it would strike the bell.
     */
    val reachesBell: Boolean
        get() {
            val at = bellAt ?: return false
            return standing.any { footing ->
                val pose = footing.pose
                val toBell = Vec3(at.x - pose.base.x, 0f, at.z - pose.base.z)
                val yaw = Math.toRadians(pose.yawDegrees.toDouble())
                val facing = Vec3(sin(yaw).toFloat(), 0f, cos(yaw).toFloat())
                kotlin.math.abs(pose.base.y - at.y) < DominoSpec.HEIGHT / 2f &&
                    toBell.length <= DominoSpec.HEIGHT + BELL_REACH &&
                    toBell.normalized().dot(facing) > FACING_THE_BELL
            }
        }

    /** How many seconds into the run the bell was rung, or null while it has not been. */
    var bellRangAfter: Float? = null
        private set

    /** Called every frame with the seconds since the last one, for things that follow the player. */
    var onFrame: ((Float) -> Unit)? = null

    var phase: RunPhase = RunPhase.EMPTY
        private set

    /** Seconds since the current run was started. */
    var runSeconds: Float = 0f
        private set

    private var lastFallen = 0
    private var secondsSinceProgress = 0f
    private var sampleTimer = 0f

    val pieceCount: Int
        get() = dominoes.size

    /** How many spots the player has picked so far (a drawn curve counts every point on it). */
    val waypointCount: Int
        get() = plan.waypoints.size

    /** How many steps Undo can take back. */
    val undoCount: Int
        get() = plan.stepCount

    /** The challenge being played, or null in free play. */
    var challenge: Challenge? = null
        private set

    /** True while nothing has been set in motion: every piece stands where it was put. */
    val isBuilding: Boolean
        get() = phase == RunPhase.EMPTY || phase == RunPhase.READY

    /**
     * True when the player may add to what they built. Only a run in full flight is left alone;
     * adding to one that has finished first stands the line back up.
     */
    val canEdit: Boolean
        get() = phase != RunPhase.RUNNING

    init {
        root.components.set(
            PhysicsWorldComponent().apply {
                // Dominoes are thin and stacked close together, so step finer than the 50 Hz default.
                simulationClock = SimulationClock(1f / 120f, 0.1f, 1f)
                solverIterations = SolverIterations(8, 2)
            }
        )
        root.addChild(roomRoot)
        root.addChild(piecesRoot)
        root.addChild(markersRoot)
    }

    /**
     * Call once [root] is in a scene, and again whenever [scanRoom] may have changed. Starts the
     * per-frame bookkeeping, and room scanning once the player has allowed it.
     */
    fun attach(scanRoom: Boolean) {
        if (scanRoom) {
            room.start()
            surfaces.start()
        }
        if (updates == null) {
            updates = root.scene?.subscribe(SceneEvents.Update::class.java) { tick(it.deltaTime) }
        }
        if (hits == null) {
            hits = root.scene?.subscribe(CollisionEvents.Enter::class.java) { onHit(it) }
        }
    }

    /** Sets the board out at [at], or moves it there. */
    fun placeBoard(at: BoardPlace) {
        board.show(at)
        Log.i(TAG, "board at ${at.centre}")
    }

    fun removeBoard() {
        board.remove()
    }

    fun dispose() {
        guide.dispose()
        board.remove()
        updates?.cancel()
        updates = null
        hits?.cancel()
        hits = null
        clacks.dispose()
        celebration.dispose()
        clearGlows()
        room.stop()
        surfaces.stop()
        clearPieces()
        removeBell()
        runCatching { bellSound?.close() }
        bellSound = null
        clearMarkers()
        clearStopMarker()
        clearPreview()
        dominoMesh?.close()
        dominoMesh = null
        fitProbe?.close()
        fitProbe = null
        dominoMaterials.values.forEach { it.close() }
        dominoMaterials.clear()
        chutes.dispose()
        shadows.dispose()
        look.dispose()
    }

    /**
     * The first real surface straight below ([x], [z]) when looking down from [fromHeight], in
     * [root] coordinates, or null when nothing scanned lies there. Pieces are ignored, so a
     * rebuild lands on the furniture and not on what was standing there before.
     */
    fun surfaceBelow(x: Float, z: Float, fromHeight: Float = PROBE_HEIGHT): SurfaceHit? {
        val scene = root.scene ?: return null
        val hit =
            scene
                .rayCast(
                    Vector3(x, fromHeight, z),
                    Vector3(0f, -1f, 0f),
                    fromHeight + 0.5f,
                    CollisionCastHitMode.NEAREST,
                    Layers.ROOM,
                    root,
                )
                .results
                .firstOrNull() ?: return null
        return SurfaceHit(hit.position.toVec3(), hit.normal.toVec3())
    }

    /**
     * The player picked [point] on a real surface. The first spot starts a line; each later spot
     * extends it with dominoes.
     *
     * @return true when the spot was accepted.
     */
    fun addWaypoint(point: Vec3): Boolean {
        if (!canEdit) return false
        // Snap to the surface under the picked point, so a pinch on the side of a table edge or
        // on a domino still lands on top of the furniture.
        val snapped = surfaceBelow(point.x, point.z, point.y + RunPlan.DROP_CLEARANCE)
        if (snapped == null || snapped.normal.y < MIN_FLATNESS) {
            Log.i(TAG, "spot rejected: no flat surface under $point")
            return false
        }
        if (!plan.add(snapped.point)) return false
        standAgainAfterARun()
        rebuild()
        Log.i(TAG, "spot ${plan.waypoints.size} at ${snapped.point}: ${drops.size} places")
        return true
    }

    /**
     * The player drew [points] across real surfaces in one pinch-and-drag. Dominoes follow the
     * curve; it joins on to whatever was built before.
     *
     * @return true when the curve was accepted.
     */
    fun addStroke(points: List<Vec3>): Boolean {
        clearPreview()
        if (!canEdit) return false
        if (!plan.addStroke(points)) return false
        standAgainAfterARun()
        rebuild()
        Log.i(TAG, "curve of ${points.size} points: ${drops.size} places")
        return true
    }

    /**
     * Stands the bell on the real surface at [point], or moves it there. The run is won when
     * something knocks against it.
     *
     * @return true when the bell was placed.
     */
    fun placeBell(point: Vec3): Boolean {
        if (!canEdit || challenge != null) return false
        val snapped = surfaceBelow(point.x, point.z, point.y + RunPlan.DROP_CLEARANCE)
        if (snapped == null || snapped.normal.y < MIN_FLATNESS) {
            Log.i(TAG, "bell rejected: no flat surface under $point")
            return false
        }
        plan.placeBell(snapped.point)
        standAgainAfterARun()
        rebuild()
        Log.i(TAG, "bell at ${snapped.point}")
        return true
    }

    /**
     * Sets up [task]: clears what was built, stands the first spot of the line at its start and
     * the bell at its end. The player builds the run between them; Undo and Clear leave these
     * two alone.
     *
     * @param guided true to show a trail of dots from the start to the bell until the player has
     *   built something: for the very first challenge a player meets.
     * @return true when both places turned out to be usable.
     */
    fun startChallenge(task: Challenge, guided: Boolean = false): Boolean {
        if (!canEdit) return false
        val start = surfaceBelow(task.start.x, task.start.z, task.start.y + RunPlan.DROP_CLEARANCE)
        val bell = surfaceBelow(task.bell.x, task.bell.z, task.bell.y + RunPlan.DROP_CLEARANCE)
        if (start == null || bell == null || start.normal.y < MIN_FLATNESS || bell.normal.y < MIN_FLATNESS) {
            Log.i(TAG, "challenge rejected: no flat surface at its start or its bell")
            return false
        }
        plan.clearAll()
        plan.add(start.point)
        plan.placeBell(bell.point)
        plan.keepAsGiven()
        challenge = task
        this.guided = guided
        guide.hide()
        standAgainAfterARun()
        rebuild()
        lightUp(task)
        val via = task.via.joinToString(";") { "${it.x},${it.y},${it.z}" }
        Log.i(TAG, "challenge: ${task.title}, start ${start.point}, via [$via], bell ${bell.point}")
        return true
    }

    /** Ends the challenge and leaves an empty room to play in freely. */
    fun leaveChallenge() {
        if (!canEdit) return
        plan.clearAll()
        challenge = null
        guided = false
        clearGlows()
        standAgainAfterARun()
        rebuild()
        Log.i(TAG, "free play")
    }

    /**
     * How the challenge went, once its run has settled: the stars earned, and how many dominoes
     * the third star takes. Null in free play or while a run has not finished.
     */
    fun challengeStars(): Pair<Int, Int>? {
        val task = challenge ?: return null
        if (phase != RunPhase.SETTLED) return null
        val showy = Stars.showy(task)
        return Stars.earned(bellRangAfter != null, untouchedCount(), reachedCount(), showy) to showy
    }

    /** How many dominoes the run got to, the ones left leaning on the bell included. */
    fun reachedCount(): Int = dominoes.size - untouchedCount()

    /**
     * How many dominoes the run never got to: nothing knocked them and they still stand exactly
     * where they were put. The one that leans on the bell after ringing it is not one of them.
     */
    fun untouchedCount(): Int =
        dominoes.indices.count { i ->
            if (dominoes[i].getName() in reached) return@count false
            val transform = dominoes[i].components[TransformComponent::class.java] ?: return@count false
            val upright = transform.quaternion.rotateVector(Vector3(0f, 1f, 0f)).y >= UNTOUCHED_TILT
            val at = transform.position
            upright && Vec3(at.x, 0f, at.z).horizontalDistanceTo(standing[i].pose.base) < UNTOUCHED_SHIFT
        }

    /**
     * Shows the player, for a few seconds, which recognised piece of furniture [task] starts on:
     * a see-through sheet over it and a bright line around its edge. The floor is not lit up. A
     * sheet that size washes out the whole view, and a line around it runs along the walls and
     * shows through the furniture standing against them, which looks like a mistake.
     */
    private fun lightUp(task: Challenge) {
        clearGlows()
        if (task.startOn == SurfaceKind.FLOOR) return
        val id = task.surfaces.firstOrNull() ?: return
        val tint = Rgb(0.25f, 1f, 0.55f)
        surfaces.sheetOver(id, Color4(tint.r, tint.g, tint.b, 0f))?.let { (sheet, material) ->
            markersRoot.addChild(sheet)
            glows.add(Glow(sheet, material, tint, GLOW_SHEET))
        }
        val corners = surfaces.all.firstOrNull { it.id.toString() == id }?.outline ?: return
        outline(corners, tint, GLOW_LINE)
    }

    /** A line of light along the closed edge through [corners]. */
    private fun outline(corners: List<Vec3>, tint: Rgb, peak: Float) {
        for (i in corners.indices) {
            val from = corners[i]
            val to = corners[(i + 1) % corners.size]
            val length = from.horizontalDistanceTo(to)
            if (length < 0.02f) continue
            val mesh = MeshResource.createBox(Vector3(GLOW_LINE_WIDTH, GLOW_LINE_WIDTH / 2f, length))
            val material =
                PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(Color4(tint.r, tint.g, tint.b, 0f)) }
            val edge = ModelEntity(mesh, material)
            edge.setName("edge")
            edge.components[TransformComponent::class.java]?.apply {
                val middle = Vec3.lerp(from, to, 0.5f)
                setPosition(Vector3(middle.x, middle.y + GLOW_LINE_WIDTH, middle.z))
                setEulerAngles(EulerAngles(0f, DominoPath.headingDegrees(from, to), 0f))
            }
            markersRoot.addChild(edge)
            glows.add(Glow(edge, material, tint, peak))
            mesh.close()
        }
    }

    /** Fades the lit-up surfaces in and out again. */
    private fun fadeGlows(deltaSeconds: Float) {
        if (glows.isEmpty()) return
        val done = ArrayList<Glow>()
        for (glow in glows) {
            glow.age += deltaSeconds
            val t = glow.age / GLOW_SECONDS
            if (t >= 1f) {
                done.add(glow)
                continue
            }
            // Up quickly, then slowly away.
            val strength = if (t < 0.15f) t / 0.15f else 1f - (t - 0.15f) / 0.85f
            glow.material.setBaseColor(Color4(glow.tint.r, glow.tint.g, glow.tint.b, glow.peak * strength))
        }
        done.forEach { it.putOut() }
        glows.removeAll(done)
    }

    private fun clearGlows() {
        glows.forEach { it.putOut() }
        glows.clear()
    }

    /** The level surfaces the headset has recognised that something could stand on, and the board if there is one. */
    fun levelSurfaces(): List<LevelSurface> =
        listOfNotNull(board.surface) + surfaces.all.mapNotNull { plane ->
            val kind = SurfaceKind.of(plane.label) ?: return@mapNotNull null
            val heights = plane.outline.map { it.y }
            val level = heights.isNotEmpty() && heights.max() - heights.min() < LEVEL_SPAN
            if (level && plane.outline.size >= 3) LevelSurface(kind, plane.outline, plane.id.toString()) else null
        }

    /**
     * The scan of the room as the challenge maker wants it. Whether a domino could stand
     * somewhere is answered by the same test that is used when one is stood up, so a challenge
     * never leads through a place where the game itself would leave a gap.
     */
    fun probe(): RoomProbe =
        object : RoomProbe {
            override fun below(x: Float, z: Float, fromHeight: Float): Ground? =
                surfaceBelow(x, z, fromHeight)?.let { Ground(it.point.y, it.normal.y >= MIN_FLATNESS) }

            override fun standsAt(x: Float, z: Float, height: Float, yawDegrees: Float): Boolean {
                // Nothing above it: not inside a sofa, not under a table where no pinch can reach.
                val open = surfaceBelow(x, z, height + Challenges.CLEAR_ABOVE) ?: return false
                if (kotlin.math.abs(open.point.y - height) > STANDS_AT_HEIGHT) return false
                val footing = footingAt(x, z, yawDegrees, height + RunPlan.DROP_CLEARANCE) ?: return false
                return kotlin.math.abs(footing.pose.base.y - height) <= STANDS_AT_HEIGHT
            }

            override fun isOpen(from: Vec3, to: Vec3): Boolean = roomDistance(from, to) == null
        }

    /**
     * The spot on a real surface that [through] covers when seen from [eye], or null when the
     * line of sight meets nothing flat. Used while drawing: the hand moves a point through the
     * air, and the line follows where that point appears to touch the furniture.
     */
    fun surfaceSeenThrough(eye: Vec3, through: Vec3): SurfaceHit? {
        val scene = root.scene ?: return null
        val direction = (through - eye).normalized()
        if (direction == Vec3.ZERO) return null
        val hit =
            scene
                .rayCast(
                    eye.toVector3(),
                    direction.toVector3(),
                    SIGHT_RANGE,
                    CollisionCastHitMode.NEAREST,
                    Layers.ROOM,
                    root,
                )
                .results
                .firstOrNull() ?: return null
        if (hit.normal.y < MIN_FLATNESS) return null
        return SurfaceHit(hit.position.toVec3(), hit.normal.toVec3())
    }

    /**
     * How far from [from] the line of sight toward [to] first meets something real, or null when
     * nothing real lies between the two points.
     */
    fun roomDistance(from: Vec3, to: Vec3): Float? {
        val scene = root.scene ?: return null
        val span = to - from
        val direction = span.normalized()
        if (direction == Vec3.ZERO) return null
        return scene
            .rayCast(
                from.toVector3(),
                direction.toVector3(),
                span.length,
                CollisionCastHitMode.NEAREST,
                Layers.ROOM,
                root,
            )
            .results
            .firstOrNull()
            ?.distance
    }

    /** Shows a dot where the curve being drawn has reached, so the player sees the line grow. */
    fun previewPoint(at: Vec3) {
        val mesh = MeshResource.createCylinder(MARKER_HEIGHT, PREVIEW_RADIUS)
        val material = RoomLook.solidUnlit(Color4(1f, 0.85f, 0.25f, 1f))
        val dot = ModelEntity(mesh, material)
        dot.setName("preview")
        dot.components[TransformComponent::class.java]?.setPosition(
            Vector3(at.x, at.y + MARKER_HEIGHT / 2f + 0.001f, at.z)
        )
        markersRoot.addChild(dot)
        preview.add(dot)
        mesh.close()
        material.close()
    }

    /** Removes the dots left by [previewPoint]. */
    fun clearPreview() {
        preview.forEach { it.destroy() }
        preview.clear()
    }

    /**
     * Replaces everything built so far with a line through [points], each snapped to the surface
     * below it. Meant for scripted setups; the dominoes are only stood up once at the end.
     *
     * @return how many dominoes were placed.
     */
    fun setWaypoints(points: List<Vec3>): Int {
        plan.clear()
        for (point in points) {
            val snapped = surfaceBelow(point.x, point.z, point.y + RunPlan.DROP_CLEARANCE)
            if (snapped != null && snapped.normal.y >= MIN_FLATNESS) plan.add(snapped.point)
        }
        rebuild()
        standUpRest()
        return dominoes.size
    }

    /**
     * Takes back the most recent spot or curve. During or after a run this also stands the rest
     * of the line back up, as Reset would.
     */
    fun undo(): Boolean {
        if (!plan.undo()) return false
        standAgainAfterARun()
        rebuild()
        return true
    }

    /** Removes everything the player has built, whatever the run is doing. */
    fun clear() {
        plan.clear()
        standAgainAfterARun()
        rebuild()
    }

    /**
     * Once a run has started, the pieces are no longer where they were stood up, so none of them
     * can be kept as they are when the line changes.
     */
    private fun standAgainAfterARun() {
        if (!isBuilding) clearPieces()
    }

    /** Puts every piece back where it was built. */
    fun reset() {
        clearPieces()
        syncPieces()
        Log.i(TAG, "reset: standing the line up again")
    }

    /** Starts the chain reaction by tipping the first domino toward the second. */
    fun go() {
        if (phase != RunPhase.READY) return
        // Dominoes still waiting to be stood up, or still rising, are finished at once.
        standUpRest()
        faces.forEach { growFace(it, 1f) }
        if (dominoes.isEmpty()) return
        val first = dominoes.first()
        val yaw = Math.toRadians(standing.first().pose.yawDegrees.toDouble())
        val forward = Vec3(sin(yaw).toFloat(), 0f, cos(yaw).toFloat())
        val axis = Vec3.UP.cross(forward) // spinning about this axis tips the top toward `forward`
        first.components.set(
            PhysicsVelocityComponent().apply {
                linearVelocity = (forward * PUSH_SPEED).toVector3()
                angularVelocity = (axis * PUSH_SPIN).toVector3()
            }
        )
        setMarkersVisible(false)
        clearStopMarker()
        bellRangAfter = null
        reached.clear()
        reached.add(first.getName())
        clacksAtGo = clacks.played
        phase = RunPhase.RUNNING
        runSeconds = 0f
        lastFallen = 0
        secondsSinceProgress = 0f
        sampleTimer = 0f
        Log.i(TAG, "go: pushing domino 0 of ${dominoes.size} (${fallenCount()} already down)")
    }

    /** How many dominoes are lying down (tilted more than about 45 degrees). */
    fun fallenCount(): Int = dominoes.count { isDown(it) }

    private fun isDown(domino: Entity): Boolean {
        val rotation = domino.components[TransformComponent::class.java]?.quaternion ?: return false
        return rotation.rotateVector(Vector3(0f, 1f, 0f)).y < 0.7f
    }

    /** The surface under a ball at [at]: the room, or the chute it rolls down. */
    private fun groundUnderABall(at: Vec3): SurfaceHit? {
        val scene = root.scene ?: return null
        val hit =
            scene
                .rayCast(at.toVector3(), Vector3(0f, -1f, 0f), BALL_SHADOW_REACH, CollisionCastHitMode.NEAREST, Layers.UNDER_A_BALL, root)
                .results
                .firstOrNull() ?: return null
        return SurfaceHit(hit.position.toVec3(), hit.normal.toVec3())
    }

    /** Raw numbers behind the test-fit at ([x], [z]), for debugging. */
    fun describeFit(x: Float, z: Float, yawDegrees: Float, fromHeight: Float): String {
        val scene = root.scene ?: return "no scene"
        val centre = surfaceBelow(x, z, fromHeight)
        val shape = ShapeResource.createBox(Vector3(DominoSpec.WIDTH, DominoSpec.HEIGHT, DominoSpec.THICKNESS))
        val startY = fromHeight + DominoSpec.HEIGHT / 2f
        val results =
            scene
                .convexCast(
                    shape,
                    Vector3(x, startY, z),
                    EulerAngles(0f, yawDegrees, 0f).toQuat(),
                    Vector3(0f, -1f, 0f),
                    startY + 0.5f,
                    CollisionCastHitMode.NEAREST,
                    Layers.ROOM,
                    root,
                )
                .results
        shape.close()
        val stop = results.firstOrNull()
        return "centreY=${centre?.point?.y} startY=$startY hits=${results.size} distance=${stop?.distance} " +
            "hitPos=${stop?.position} hitNormal=${stop?.normal} footing=${footingAt(x, z, yawDegrees, fromHeight)}"
    }

    /** One line describing every domino that is not standing where it was put, for debugging. */
    fun describeDisturbed(): String {
        val up = Vector3(0f, 1f, 0f)
        val lines = ArrayList<String>()
        dominoes.forEachIndexed { i, domino ->
            val transform = domino.components[TransformComponent::class.java] ?: return@forEachIndexed
            val tilt = transform.quaternion.rotateVector(up).y
            val p = transform.position
            val planned = standing[i].pose.base
            val moved = Vec3(p.x, 0f, p.z).horizontalDistanceTo(planned)
            if (tilt < 0.98f || moved > 0.01f) {
                lines.add("#$i upY=${"%.2f".format(tilt)} moved=${"%.3f".format(moved)} at (${"%.2f".format(p.x)}, ${"%.2f".format(p.y)}, ${"%.2f".format(p.z)})")
            }
        }
        return if (lines.isEmpty()) "all ${dominoes.size} standing as placed" else lines.joinToString("; ")
    }

    /** Two things touched. During a run, one domino knocking another is heard as a clack. */
    private fun onHit(hit: CollisionEvents.Enter) {
        if (phase != RunPhase.RUNNING) return
        val first = hit.entityA?.getName() ?: return
        val second = hit.entityB?.getName() ?: return
        val dominoOrBall = { name: String -> name.startsWith(DOMINO_PREFIX) || chutes.isBall(name) }
        if (!dominoOrBall(first) || !dominoOrBall(second)) return
        reached.add(first)
        reached.add(second)
        // Each knock is reported twice, once from either domino; the second is dropped as too soon.
        clacks.clack(hit.position.toVec3(), hit.impulse.toVec3().length / HARD_KNOCK)
    }

    private fun tick(deltaSeconds: Float) {
        onFrame?.invoke(deltaSeconds)
        standUpSome(deltaSeconds)
        growFaces(deltaSeconds)
        followShadows()
        chutes.onFrame(deltaSeconds) { at -> groundUnderABall(at) }
        clacks.onFrame(deltaSeconds)
        celebration.onFrame(deltaSeconds)
        guide.onFrame(deltaSeconds)
        fadeGlows(deltaSeconds)
        swellBell(deltaSeconds)
        if (phase != RunPhase.RUNNING) return
        runSeconds += deltaSeconds
        secondsSinceProgress += deltaSeconds
        sampleTimer += deltaSeconds
        if (sampleTimer < SAMPLE_INTERVAL) return
        sampleTimer = 0f
        letGoOfLostDominoes()
        val fallen = fallenCount()
        // A ball on its way down a chute is the run going on, though no domino falls meanwhile.
        if (fallen != lastFallen || chutes.anyRolling()) {
            lastFallen = fallen
            secondsSinceProgress = 0f
        }
        if (fallen == dominoes.size || secondsSinceProgress > SETTLE_SECONDS) {
            phase = RunPhase.SETTLED
            Log.i(
                TAG,
                "settled: $fallen of ${dominoes.size} fell in " +
                    "${"%.2f".format(runSeconds - secondsSinceProgress)} s, ${clacks.played - clacksAtGo} clacks",
            )
            // A run that rang the bell did what it was built for, wherever it ended.
            if (fallen < dominoes.size && bellRangAfter == null) markWhereItStopped()
            challengeStars()?.let { (stars, showy) ->
                Log.i(TAG, "challenge stars: $stars of ${Stars.MOST} (${reachedCount()} reached, ${untouchedCount()} untouched, $showy for the third)")
            }
        }
    }

    /** Makes the bell in the room match the plan: stands it, moves it or takes it away. */
    private fun syncBell() {
        val wanted = plan.bell
        if (wanted == bellAt) return
        removeBell()
        if (wanted != null) standBell(wanted)
    }

    /**
     * Builds the bell at [at]: a low base, a dome and a knob, about as wide as a domino is tall.
     * It does not move; what matters is that something knocks against it.
     */
    private fun standBell(at: Vec3) {
        val scene = root.scene ?: return
        val domeCentre = BELL_BASE_HEIGHT + BELL_DOME_RADIUS * 0.6f
        val entity = Entity()
        entity.setName(BELL_NAME)
        entity.components.set(
            TransformComponent(
                Vector3(at.x, at.y + domeCentre, at.z),
                EulerAngles(0f, 0f, 0f),
                Vector3(1f, 1f, 1f),
            )
        )
        val brass = RoomLook.solidPbr(Color4(1f, 0.76f, 0.2f, 1f), roughness = 0.3f, metallic = 0.7f)
        val dark = RoomLook.solidPbr(Color4(0.16f, 0.13f, 0.11f, 1f), roughness = 0.6f, metallic = 0.2f)
        fun part(mesh: MeshResource, material: PhysicallyBasedMaterial, height: Float) {
            val model = ModelEntity(mesh, material)
            model.components[TransformComponent::class.java]?.setPosition(Vector3(0f, height - domeCentre, 0f))
            entity.addChild(model)
            mesh.close()
        }
        part(MeshResource.createCylinder(BELL_BASE_HEIGHT, BELL_BASE_RADIUS), dark, BELL_BASE_HEIGHT / 2f)
        part(MeshResource.createSphere(BELL_DOME_RADIUS), brass, domeCentre)
        part(MeshResource.createSphere(BELL_KNOB_RADIUS), dark, domeCentre + BELL_DOME_RADIUS)
        brass.close()
        dark.close()

        val shape = ShapeResource.createSphere(BELL_REACH)
        val surface = PhysicsMaterialResource(0.6f, 0.5f, 0.2f)
        // No RigidBodyComponent: a collider without one is static.
        entity.components.set(
            CollisionComponent(
                listOf(shape),
                surface,
                CollisionResponseMode.COLLIDER_FULL,
                Layers.GOAL_FILTER,
                CollisionInfoDetailLevel.BRIEF,
            )
        )
        shape.close()
        surface.close()
        // The ring comes from where the bell stands.
        entity.components.set(
            ObjectAudioComponent(1f, Directivity(0f, 0f), DistanceAttenuationMode.FIXED, 0.3f)
        )
        piecesRoot.addChild(entity)
        bell = entity
        bellAt = at
        val bellHeight = domeCentre + BELL_DOME_RADIUS
        val patch =
            ShadowPatch.under(
                Vec3(at.x, at.y + bellHeight / 2f, at.z),
                RIGHT, Vec3.UP, FORWARD,
                BELL_BASE_RADIUS, bellHeight / 2f, BELL_BASE_RADIUS,
                at.y,
            )
        bellPatch = patch
        bellShadow = shadows.make().also { if (shadowsShown) it.place(patch) }
        bellHits =
            scene.subscribe(CollisionEvents.Enter::class.java, entity) { hit ->
                val other = if (hit.entityA == entity) hit.entityB else hit.entityA
                ringBell(other?.getName().orEmpty())
            }
        // A recording is released together with its last player unless it is made global. Without
        // that the bell rang once and was silent ever after.
        if (bellSound == null) {
            bellSound =
                runCatching {
                        AudioResource.load("bell", "asset://audio/bell.wav", LoadType.FROM_ASSETS).apply { toGlobal() }
                    }
                    .onFailure { Log.w(TAG, "the bell has no sound", it) }
                    .getOrNull()
        }
        bellRing =
            bellSound?.let { sound ->
                runCatching { entity.prepareAudio(sound) }
                    .onFailure { Log.w(TAG, "the bell's sound could not be made ready", it) }
                    .getOrNull()
            }
    }

    /** Something touched the bell. The first touch of a run by one of the pieces is the win. */
    private fun ringBell(by: String) {
        if (phase != RunPhase.RUNNING || bellRangAfter != null) return
        if (!by.startsWith(DOMINO_PREFIX) && !chutes.isBall(by)) return
        reached.add(by)
        bellRangAfter = runSeconds
        bellSwell = BELL_SWELL_SECONDS
        val heard =
            runCatching {
                    val ring = bellRing
                    ring != null && ring.stop().let { ring.play() }
                }
                .onFailure { Log.w(TAG, "could not play the bell", it) }
                .getOrDefault(false)
        Log.i(TAG, "bell rang after ${"%.2f".format(runSeconds)} s, struck by $by, sound ${if (heard) "started" else "FAILED"}")
        bellAt?.let { at ->
            celebration.sparkle(Vec3(at.x, at.y + BELL_BASE_HEIGHT + BELL_DOME_RADIUS, at.z))
            if (challenge != null) celebration.fanfareSoon(at, FANFARE_DELAY)
        }
    }

    /** The bell swells for a moment when it rings, so the win is seen as well as heard. */
    private fun swellBell(deltaSeconds: Float) {
        if (bellSwell <= 0f) return
        bellSwell = maxOf(0f, bellSwell - deltaSeconds)
        val size = 1f + BELL_SWELL * sin(PI.toFloat() * (1f - bellSwell / BELL_SWELL_SECONDS))
        bell?.components?.get(TransformComponent::class.java)?.setScaleVector(Vector3(size, size, size))
    }

    private fun removeBell() {
        bellHits?.cancel()
        bellHits = null
        runCatching { bellRing?.close() }
        bellRing = null
        bell?.destroy()
        bell = null
        bellShadow?.remove()
        bellShadow = null
        bellPatch = null
        bellAt = null
        bellRangAfter = null
        bellSwell = 0f
    }

    /** True when a domino standing at [pose] would stand on or against the bell. */
    private fun standsOnBell(pose: DominoPose): Boolean {
        val at = bellAt ?: return false
        if (kotlin.math.abs(pose.base.y - at.y) > DominoSpec.HEIGHT) return false
        return DominoPath.footprintTouchesCircle(pose, at, BELL_REACH + BELL_GAP)
    }

    /**
     * Shows the player where the chain broke: a bright disc under the first domino that was
     * left standing, with a thin beacon above it that can be seen from across the room.
     */
    private fun markWhereItStopped() {
        val index = dominoes.indices.firstOrNull { !isDown(dominoes[it]) && (it == 0 || isDown(dominoes[it - 1])) }
        if (index == null) return
        val at = standing[index].pose.base
        stoppedAt = at
        val color = Color4(1f, 0.55f, 0.1f, 1f)
        stopMarker.add(
            pillar(STOP_DISC_RADIUS, MARKER_HEIGHT, Vec3(at.x, at.y + MARKER_HEIGHT / 2f + 0.001f, at.z), color)
        )
        stopMarker.add(
            pillar(STOP_BEACON_RADIUS, STOP_BEACON_HEIGHT, Vec3(at.x, at.y + STOP_BEACON_LIFT, at.z), color)
        )
        Log.i(TAG, "stopped at domino $index of ${dominoes.size}, at $at")
    }

    private fun clearStopMarker() {
        stopMarker.forEach { it.destroy() }
        stopMarker.clear()
        stoppedAt = null
    }

    /** An upright, unlit cylinder centred on [centre], for marks that nothing collides with. */
    private fun pillar(radius: Float, height: Float, centre: Vec3, color: Color4): Entity {
        val mesh = MeshResource.createCylinder(height, radius)
        val material = RoomLook.solidUnlit(color)
        val entity = ModelEntity(mesh, material)
        entity.setName("marker")
        entity.components[TransformComponent::class.java]?.setPosition(centre.toVector3())
        markersRoot.addChild(entity)
        mesh.close()
        material.close()
        return entity
    }

    /**
     * Brings the line in step with the plan. Dominoes at the start of the line whose drops have
     * not changed stay as they are; the rest are worked out and stood up over the next frames,
     * so extending a long line costs no more than its new part.
     */
    private fun rebuild() {
        val started = System.nanoTime()
        syncBell()
        // Where the line drops off high furniture, a chute and its ball take over.
        val planned = Slides.plan(plan.dominoDrops(), probe())
        planned.refused.forEach { Log.i(TAG, "no chute for ${it.detail}") }
        chuteRefused = planned.refused.firstOrNull()?.why
        chutes.sync(planned.slides)
        val wanted = planned.drops
        var keep = 0
        // Where the bell moved, every place has to be tested again.
        if (bellAt == fittedAroundBell) {
            while (keep < drops.size && keep < wanted.size && drops[keep] == wanted[keep]) keep++
        }
        while (fitted.size > keep) fitted.removeAt(fitted.lastIndex)
        while (faces.isNotEmpty() && faces.last().drop >= keep) removeDomino(dominoes.lastIndex)
        dealt = minOf(dealt, keep)
        drops = wanted
        fittedAroundBell = bellAt
        syncPieces()
        Log.i(TAG, "rebuilt: ${drops.size} places, the first $keep unchanged, in ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    /**
     * Where the domino for [drop] can actually stand, or null when there is no good place.
     *
     * A domino that starts on a real step, touching something beside it (the foot of a lamp) or
     * inside one of the dominoes in [taken] is shoved aside by the physics the moment it appears,
     * and can take the whole line down before the player presses Go. So each place is
     * test-fitted first; if the domino does not fit where planned, it is nudged a little along
     * the line to a spot where it does.
     */
    private fun standingPlace(drop: DominoDrop, taken: List<Footing>): Footing? {
        val yaw = Math.toRadians(drop.yawDegrees.toDouble())
        val forwardX = sin(yaw).toFloat()
        val forwardZ = cos(yaw).toFloat()
        for (nudge in NUDGES) {
            val x = drop.x + forwardX * nudge
            val z = drop.z + forwardZ * nudge
            val footing = footingAt(x, z, drop.yawDegrees, drop.fromHeight) ?: continue
            if (standsOnBell(footing.pose)) continue
            // Where the line crosses itself, a place may already hold a domino of the earlier pass.
            if (taken.none { DominoPath.footprintsOverlap(it.pose, footing.pose) }) return footing
        }
        return null
    }

    /**
     * How a domino would stand when lowered straight down at ([x], [z]) facing [yawDegrees], or
     * null when it cannot stand there.
     *
     * Rays under the centre and the four corners of the footprint measure the ground:
     * - level ground: the domino stands on it directly;
     * - slightly uneven ground (the lip of a rug, a bumpy scan): the domino stands at the highest
     *   of those points on an invisible pad, because one resting half on a rug topples sideways;
     * - a real step, or nothing under a corner: no footing.
     *
     * Then the whole domino shape is lowered from above. If it is stopped before reaching that
     * height, something stands in the space the domino would occupy (the foot of a lamp).
     */
    internal fun footingAt(x: Float, z: Float, yawDegrees: Float, fromHeight: Float): Footing? {
        val scene = root.scene ?: return null
        val centre = surfaceBelow(x, z, fromHeight) ?: return null
        if (centre.normal.y < MIN_FLATNESS) return null
        var lowest = centre.point.y
        var highest = centre.point.y
        var levellest = centre.normal.y

        val yaw = Math.toRadians(yawDegrees.toDouble())
        val forwardX = sin(yaw).toFloat()
        val forwardZ = cos(yaw).toFloat()
        val along = DominoSpec.THICKNESS / 2f + FIT_MARGIN // half extent in the direction of the line
        val across = DominoSpec.WIDTH / 2f + FIT_MARGIN // half extent across the line
        for (a in SIGNS) {
            for (b in SIGNS) {
                val cornerX = x + forwardX * along * a + forwardZ * across * b
                val cornerZ = z + forwardZ * along * a - forwardX * across * b
                val corner = surfaceBelow(cornerX, cornerZ, fromHeight) ?: return null
                lowest = minOf(lowest, corner.point.y)
                highest = maxOf(highest, corner.point.y)
                levellest = minOf(levellest, corner.normal.y)
            }
        }
        if (highest - lowest > MAX_PADDED_STEP) return null

        val shape =
            fitProbe
                ?: ShapeResource.createBox(
                        Vector3(
                            DominoSpec.WIDTH + 2 * FIT_MARGIN,
                            DominoSpec.HEIGHT,
                            DominoSpec.THICKNESS + 2 * FIT_MARGIN,
                        )
                    )
                    .also {
                        it.toGlobal()
                        fitProbe = it
                    }
        val startY = fromHeight + DominoSpec.HEIGHT / 2f
        val stop =
            scene
                .convexCast(
                    shape,
                    Vector3(x, startY, z),
                    EulerAngles(0f, yawDegrees, 0f).toQuat(),
                    Vector3(0f, -1f, 0f),
                    startY + 0.5f,
                    CollisionCastHitMode.NEAREST,
                    Layers.ROOM,
                    root,
                )
                .results
                .firstOrNull() ?: return null
        val stoppedAt = startY - stop.distance - DominoSpec.HEIGHT / 2f
        if (stoppedAt - highest > LEVEL_TOLERANCE) return null
        return Footing(
            DominoPose(Vec3(x, highest, z), yawDegrees),
            // On ground that is uneven, or tilted even a little, the domino gets a level pad: on
            // the slanted faces of a scanned ridge it rocks, and the bed frame's edge tipped one
            // over backwards before Go although its corners were within a millimetre.
            padded = highest - lowest > LEVEL_TOLERANCE || levellest < LEVEL_NORMAL,
        )
    }

    /** After the line changed: the marks, the guide and the phase follow it, and every ball waits on its landing. */
    private fun syncPieces() {
        chutes.resetBalls()
        standingStarted = System.nanoTime()
        standingWork = 0L
        standingFrames = 0
        clearStopMarker()
        bellRangAfter = null
        refreshMarkers()
        phase = if (drops.isEmpty()) RunPhase.EMPTY else RunPhase.READY
        runSeconds = 0f
        refreshGuide()
    }

    /**
     * Shows the guide trail while a guided challenge waits for its first line, and takes it away
     * as soon as the player has built something; it comes back if they undo all of it.
     */
    private fun refreshGuide() {
        val task = challenge
        if (!guided || task == null || plan.stepCount > 0 || phase != RunPhase.EMPTY) {
            if (guide.isShown) Log.i(TAG, "guide trail hidden")
            guide.hide()
            return
        }
        if (!guide.isShown) {
            val points = guidePoints(task)
            guide.show(points)
            Log.i(TAG, "guide trail of ${points.size} dots")
        }
    }

    /**
     * Dots every few centimetres along a way [task] can be done, each on the ground below it,
     * clear of the green disc at the start and of the bell.
     */
    private fun guidePoints(task: Challenge): List<Vec3> {
        val corners = listOf(task.start) + task.via + task.bell
        val top = corners.maxOf { it.y } + GUIDE_LOOK_FROM
        val points = ArrayList<Vec3>()
        var travelled = 0f
        var next = GUIDE_CLEAR_OF_START
        for ((from, to) in corners.zipWithNext()) {
            val leg = from.horizontalDistanceTo(to)
            while (leg > 0f && next <= travelled + leg && next <= task.length - GUIDE_CLEAR_OF_BELL) {
                val point = Vec3.lerp(from, to, (next - travelled) / leg)
                surfaceBelow(point.x, point.z, top)?.let { points.add(it.point) }
                next += GUIDE_SPACING
            }
            travelled += leg
        }
        return points
    }

    /**
     * A domino that ran off the edge of the board falls into nothing. Once it is well below
     * where it stood, it is let go of, rather than left falling for ever.
     */
    private fun letGoOfLostDominoes() {
        dominoes.forEachIndexed { i, domino ->
            if (!domino.enabled) return@forEachIndexed
            val y = domino.components[TransformComponent::class.java]?.position?.y ?: return@forEachIndexed
            if (y < standing[i].pose.base.y - LOST_BELOW) domino.enabled = false
        }
    }

    /**
     * Deals with the next few [drops]: works out where each domino can stand and stands it up,
     * from the start of the line on, as many as [STAND_UP_RATE] allows and the frame's time
     * budget leaves room for.
     */
    private fun standUpSome(deltaSeconds: Float) {
        if (dealt >= drops.size) return
        val started = System.nanoTime()
        val most = (STAND_UP_RATE * deltaSeconds).roundToInt().coerceAtLeast(1)
        var stood = 0
        while (dealt < drops.size && stood < most && System.nanoTime() - started < FRAME_BUDGET_NANOS) {
            if (dealNext()) stood++
        }
        standingWork += System.nanoTime() - started
        standingFrames++
        if (dealt >= drops.size) doneStanding()
    }

    /** Stands up every domino still waiting, at once. */
    private fun standUpRest() {
        if (dealt >= drops.size) return
        val started = System.nanoTime()
        while (dealt < drops.size) dealNext()
        standingWork += System.nanoTime() - started
        doneStanding()
    }

    /** Where the next drop's domino stands, worked out unless it is known, and stands it up. True if one stood up. */
    private fun dealNext(): Boolean {
        val index = dealt++
        val footing = if (index < fitted.size) fitted[index] else standingPlace(drops[index], standing).also { fitted.add(it) }
        if (footing == null) return false
        standUp(dominoes.size, footing, index)
        return true
    }

    private fun doneStanding() {
        // Places were planned but not one domino fits: there is nothing to run.
        if (dominoes.isEmpty() && phase == RunPhase.READY) phase = RunPhase.EMPTY
        Log.i(
            TAG,
            "stood up ${dominoes.size} dominoes over $standingFrames frames in " +
                "${(System.nanoTime() - standingStarted) / 1_000_000} ms (${standingWork / 1_000_000} ms of work)",
        )
    }

    private fun standUp(index: Int, footing: Footing, drop: Int) {
        val pose = footing.pose
        val size = Vector3(DominoSpec.WIDTH, DominoSpec.HEIGHT, DominoSpec.THICKNESS)
        // toGlobal() keeps a shared resource alive when a domino that uses it is destroyed;
        // without it the SDK releases the resource with its last user.
        val mesh =
            dominoMesh
                ?: MeshResource.createBox(size, 0.002f).also {
                    it.toGlobal()
                    dominoMesh = it
                }
        val colorKey = index % Palette.RUN_PERIOD
        val material =
            dominoMaterials.getOrPut(colorKey) {
                val color = Palette.runColor(index)
                RoomLook.solidPbr(Color4(color.r, color.g, color.b, 1f), roughness = 0.45f, metallic = 0f).apply { toGlobal() }
            }
        // generateByShapesAndDensity consumes (closes) the shapes it is given, so it gets a
        // throwaway shape and the result is copied for each domino.
        val massTemplate =
            dominoMass
                ?: MassProperties.generateByShapesAndDensity(
                        listOf(ShapeResource.createBox(size)),
                        DominoSpec.DENSITY,
                    )
                    .also { dominoMass = it }
        val shape = ShapeResource.createBox(size)
        val surface = PhysicsMaterialResource(0.6f, 0.5f, 0.05f)

        // The body takes part in the physics; the face is what is seen of it.
        val domino = Entity()
        domino.setName("$DOMINO_PREFIX$index")
        domino.components.set(
            TransformComponent(
                Vector3(pose.base.x, pose.base.y + DominoSpec.HEIGHT / 2f + REST_GAP, pose.base.z),
                EulerAngles(0f, pose.yawDegrees, 0f),
                Vector3(1f, 1f, 1f),
            )
        )
        domino.components.set(
            CollisionComponent(
                listOf(shape),
                surface,
                CollisionResponseMode.COLLIDER_FULL,
                Layers.PIECE_FILTER,
                CollisionInfoDetailLevel.BRIEF,
            )
        )
        domino.components.set(RigidBodyComponent(MassProperties(massTemplate), RigidBodyMode.DYNAMIC))
        val model = ModelEntity(mesh, material)
        model.setName("face")
        domino.addChild(model)
        piecesRoot.addChild(domino)
        dominoes.add(domino)
        pads.add(if (footing.padded) levelPad(pose) else null)
        standing.add(footing)
        val face = Face(model, shadows.make(), drop)
        faces.add(face)
        growFace(face, 0f)
        shape.close()
        surface.close()
    }

    /** Lets every domino that is still rising rise a little more. */
    private fun growFaces(deltaSeconds: Float) {
        for (face in faces) if (face.grown < 1f) growFace(face, face.grown + deltaSeconds / RISE_SECONDS)
    }

    /**
     * Shows [face] [grown] of the way up: it rises from the ground, overshoots a little and
     * settles, like a domino set down smartly. Only the face changes size, never the body.
     */
    private fun growFace(face: Face, grown: Float) {
        face.grown = grown.coerceIn(0f, 1f)
        val t = face.grown
        // An ease-out with a small overshoot near the end.
        val rise = if (t >= 1f) 1f else 1f + (1f + RISE_OVERSHOOT) * (t - 1f) * (t - 1f) * (t - 1f) + RISE_OVERSHOOT * (t - 1f) * (t - 1f)
        val height = rise.coerceAtLeast(0.02f)
        face.model.components[TransformComponent::class.java]?.apply {
            setScaleVector(Vector3(1f, height, 1f))
            // The bottom stays on the ground while the top rises.
            setPosition(Vector3(0f, (height - 1f) * DominoSpec.HEIGHT / 2f, 0f))
        }
    }

    /**
     * Keeps every domino's shadow under it: on the ground it was stood on while it stands
     * there, and on whatever real surface is below it once it moves.
     */
    private fun followShadows() {
        if (!shadowsShown) return
        val right = Vector3(1f, 0f, 0f)
        val up = Vector3(0f, 1f, 0f)
        val forward = Vector3(0f, 0f, 1f)
        for (i in dominoes.indices) {
            val domino = dominoes[i]
            val face = faces[i]
            if (!domino.enabled) {
                face.shadow.hide()
                continue
            }
            val transform = domino.components[TransformComponent::class.java] ?: continue
            val p = transform.position
            val q = transform.quaternion
            if (!face.moved(p.x, p.y, p.z, q.x, q.y, q.z, q.w)) continue
            val placed = standing[i].pose.base
            val ground =
                if (Vec3(p.x, 0f, p.z).horizontalDistanceTo(placed) < UNTOUCHED_SHIFT && q.rotateVector(up).y >= UNTOUCHED_TILT) {
                    placed.y
                } else {
                    surfaceBelow(p.x, p.z, p.y + DominoSpec.HEIGHT / 2f)?.point?.y
                }
            if (ground == null) {
                face.shadow.hide()
                continue
            }
            val patch =
                ShadowPatch.under(
                    p.toVec3(),
                    q.rotateVector(right).toVec3(),
                    q.rotateVector(up).toVec3(),
                    q.rotateVector(forward).toVec3(),
                    DominoSpec.WIDTH / 2f,
                    DominoSpec.HEIGHT / 2f,
                    DominoSpec.THICKNESS / 2f,
                    ground,
                )
            face.shadow.place(patch, face.grown)
        }
    }

    /** Shows or hides every shadow, to compare. */
    fun showShadows(shown: Boolean) {
        shadowsShown = shown
        faces.forEach {
            it.shadowFor.fill(Float.NaN)
            if (!shown) it.shadow.hide()
        }
        bellShadow?.let { shadow -> if (shown) bellPatch?.let { shadow.place(it) } else shadow.hide() }
        Log.i(TAG, "shadows ${if (shown) "on" else "off"}")
    }

    /** An invisible, static, level slab with its top at the domino's base. */
    private fun levelPad(pose: DominoPose): Entity {
        val size =
            Vector3(
                DominoSpec.WIDTH + 2 * FIT_MARGIN,
                PAD_THICKNESS,
                DominoSpec.THICKNESS + 2 * FIT_MARGIN,
            )
        val shape = ShapeResource.createBox(size)
        val surface = PhysicsMaterialResource(0.8f, 0.7f, 0.05f)
        val pad = Entity()
        pad.setName("pad")
        pad.components.set(
            TransformComponent(
                Vector3(pose.base.x, pose.base.y - PAD_THICKNESS / 2f, pose.base.z),
                EulerAngles(0f, pose.yawDegrees, 0f),
                Vector3(1f, 1f, 1f),
            )
        )
        // No RigidBodyComponent: a collider without one is static.
        pad.components.set(
            CollisionComponent(
                listOf(shape),
                surface,
                CollisionResponseMode.COLLIDER_FULL,
                Layers.PAD_FILTER,
                CollisionInfoDetailLevel.BRIEF,
            )
        )
        piecesRoot.addChild(pad)
        shape.close()
        surface.close()
        return pad
    }

    private fun clearPieces() {
        for (i in dominoes.lastIndex downTo 0) removeDomino(i)
        dealt = 0
    }

    private fun removeDomino(index: Int) {
        dominoes.removeAt(index).destroy()
        pads.removeAt(index)?.destroy()
        standing.removeAt(index)
        faces.removeAt(index).shadow.remove()
    }

    /**
     * Small glowing discs on the surface: green where the line starts, white where the next
     * pinch will continue from. They have no collider, so they never affect the run or block a pinch.
     */
    private fun refreshMarkers() {
        clearMarkers()
        val points = plan.waypoints
        if (points.isEmpty()) return
        val green = Color4(0.25f, 1f, 0.55f, 1f)
        val start = points.first()
        if (challenge != null) {
            // The start of a challenge has to be found from across the room: a wide disc, and a
            // beacon floating above it.
            markers.add(pillar(START_DISC_RADIUS, MARKER_HEIGHT, Vec3(start.x, start.y + MARKER_HEIGHT / 2f + 0.001f, start.z), green))
            markers.add(pillar(STOP_BEACON_RADIUS, STOP_BEACON_HEIGHT, Vec3(start.x, start.y + STOP_BEACON_LIFT, start.z), green))
        } else {
            addMarker(start, green)
        }
        if (points.size > 1) addMarker(points.last(), Color4(1f, 1f, 1f, 1f))
    }

    private fun addMarker(at: Vec3, color: Color4) {
        markers.add(pillar(MARKER_RADIUS, MARKER_HEIGHT, Vec3(at.x, at.y + MARKER_HEIGHT / 2f + 0.001f, at.z), color))
    }

    private fun setMarkersVisible(visible: Boolean) {
        markers.forEach { it.enabled = visible }
    }

    private fun clearMarkers() {
        markers.forEach { it.destroy() }
        markers.clear()
    }

    private companion object {
        const val TAG = "Topple.World"
        const val DOMINO_PREFIX = "domino_"

        /** A domino tilted less and shifted less than this has not been touched by the run. */
        const val UNTOUCHED_TILT = 0.97f
        const val UNTOUCHED_SHIFT = 0.01f

        /** How long a recognised surface stays lit up, and how strongly at most. */
        const val GLOW_SECONDS = 3.5f
        const val GLOW_SHEET = 0.22f
        const val GLOW_LINE = 0.95f
        const val GLOW_LINE_WIDTH = 0.016f

        /** How long after the bell the fanfare starts, in seconds. */
        const val FANFARE_DELAY = 0.35f

        /** How squarely a domino must face the bell to strike it when it falls: the cosine of the angle. */
        const val FACING_THE_BELL = 0.7f

        /** The guide trail: a dot this often along the way, in metres, clear of the start and the bell. */
        const val GUIDE_SPACING = 0.07f
        const val GUIDE_CLEAR_OF_START = 0.09f
        const val GUIDE_CLEAR_OF_BELL = 0.09f

        /** How far above the highest end of the way the ground under the trail is looked for, in metres. */
        const val GUIDE_LOOK_FROM = 0.3f

        /** A domino this far below where it stood, in metres, has fallen off the edge of everything. */
        const val LOST_BELOW = 1.0f

        /** A domino that would stand this far above or below the surface asked about is not on it. */
        const val STANDS_AT_HEIGHT = 0.03f

        /** A recognised surface whose corners differ in height by less than this, in metres, is level. */
        const val LEVEL_SPAN = 0.03f

        /** Height the downward probe starts from by default; above head height, below most ceilings. */
        const val PROBE_HEIGHT = 2.4f

        /** A surface counts as flat enough to stand a domino on when its normal is this close to up. */
        const val MIN_FLATNESS = 0.97f

        /** Dominoes start a hair above the surface so they settle instead of starting interpenetrated. */
        const val REST_GAP = 0.001f

        val SIGNS = floatArrayOf(-1f, 1f)

        /** Clear, level space required around a domino's footprint, in metres. */
        const val FIT_MARGIN = 0.006f

        /** Height differences under a footprint smaller than this count as level, in metres. */
        const val LEVEL_TOLERANCE = 0.001f

        /** Ground whose normal leans further from straight up than this (about 2.5 degrees) is not level. */
        const val LEVEL_NORMAL = 0.999f

        /**
         * The largest unevenness under a footprint that a level pad may bridge, in metres. A rug
         * is well under this; anything bigger is a real step and a domino should not span it.
         */
        const val MAX_PADDED_STEP = 0.015f

        const val PAD_THICKNESS = 0.01f

        /** Offsets along the line, in metres, tried in order when a domino cannot stand where planned. */
        val NUDGES = floatArrayOf(0f, 0.012f, -0.012f, 0.024f, -0.024f)

        /** How far a line of sight is followed when projecting a drawn point onto the room. */
        const val SIGHT_RANGE = 8f

        const val PREVIEW_RADIUS = 0.012f
        const val MARKER_RADIUS = 0.022f
        const val MARKER_HEIGHT = 0.004f

        /** The disc under the first domino of a challenge. */
        const val START_DISC_RADIUS = 0.05f

        /** The mark where a run stopped: a disc wider than a domino, and a beacon floating above it. */
        const val STOP_DISC_RADIUS = 0.055f
        const val STOP_BEACON_RADIUS = 0.005f
        const val STOP_BEACON_HEIGHT = 0.16f
        const val STOP_BEACON_LIFT = 0.24f

        /**
         * The push, in newton seconds, of one domino knocking the next about as hard as they ever
         * do. Measured along a run: knocks range from about 0.004 to 0.011.
         */
        const val HARD_KNOCK = 0.012f

        const val BELL_NAME = "bell"
        const val BELL_BASE_RADIUS = 0.045f
        const val BELL_BASE_HEIGHT = 0.012f
        const val BELL_DOME_RADIUS = 0.036f
        const val BELL_KNOB_RADIUS = 0.008f

        /** How far from its middle the bell can be struck: a little more than the dome, to take in the base. */
        const val BELL_REACH = 0.045f

        /** Free floor kept between the bell and the nearest domino, in metres. */
        const val BELL_GAP = 0.008f

        /** How much and for how long the bell swells when it rings. */
        const val BELL_SWELL = 0.3f
        const val BELL_SWELL_SECONDS = 0.45f

        /**
         * Dominoes stood up per second while a line rises (a wave running along it at 6 m/s),
         * and the most time spent on that in one frame (a domino takes about a millisecond and
         * a half in the emulator).
         */
        const val STAND_UP_RATE = 120f
        const val FRAME_BUDGET_NANOS = 5_000_000L

        /** How long one domino takes to rise, in seconds, and how far past full height it goes, roughly. */
        const val RISE_SECONDS = 0.16f
        const val RISE_OVERSHOOT = 1.7f

        /** How far below a ball its shadow is looked for, in metres. */
        const val BALL_SHADOW_REACH = 2f

        /** Movement smaller than this, in metres (or quaternion parts), leaves a shadow where it is. */
        const val SHADOW_STILL = 0.0005f

        val RIGHT = Vec3(1f, 0f, 0f)
        val FORWARD = Vec3(0f, 0f, 1f)

        const val PUSH_SPEED = 0.25f // m/s
        const val PUSH_SPIN = 6f // rad/s
        const val SAMPLE_INTERVAL = 0.1f
        const val SETTLE_SECONDS = 1.5f
    }
}

internal fun Vector3.toVec3() = Vec3(x, y, z)

internal fun Vec3.toVector3() = Vector3(x, y, z)
