package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.PhysicsVelocityComponent
import com.pico.spatial.core.ecs.PhysicsWorldComponent
import com.pico.spatial.core.ecs.RigidBodyComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.event.SceneEvents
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
import com.toppleroom.app.core.DominoDrop
import com.toppleroom.app.core.DominoPose
import com.toppleroom.app.core.DominoSpec
import com.toppleroom.app.core.Palette
import com.toppleroom.app.core.RunPlan
import com.toppleroom.app.core.Vec3
import kotlin.math.cos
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

    val room = RoomColliders(roomRoot)

    private val plan = RunPlan()

    /** Where dominoes should stand for the current plan. */
    private var layout: List<DominoPose> = emptyList()

    /** The domino entities, and the pose each was stood up at, in line order. */
    private val dominoes = ArrayList<Entity>()
    private val standing = ArrayList<DominoPose>()

    // Shared by every domino; creating these per piece made each pinch stall for most of a second.
    private var dominoMesh: MeshResource? = null
    private val dominoMaterials = HashMap<Int, PhysicallyBasedMaterial>()
    private var dominoMass: MassProperties? = null
    private val markers = ArrayList<Entity>()
    private var updates: Cancellable? = null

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

    /** How many spots the player has picked so far. */
    val waypointCount: Int
        get() = plan.waypoints.size

    /** True while the player may add or remove spots. */
    val isBuilding: Boolean
        get() = phase == RunPhase.EMPTY || phase == RunPhase.READY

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

    /** Call once [root] is in a scene. Starts room scanning and the per-frame bookkeeping. */
    fun attach() {
        room.start()
        if (updates == null) {
            updates = root.scene?.subscribe(SceneEvents.Update::class.java) { tick(it.deltaTime) }
        }
    }

    fun dispose() {
        updates?.cancel()
        updates = null
        room.stop()
        clearPieces()
        clearMarkers()
        dominoMesh?.close()
        dominoMesh = null
        dominoMaterials.values.forEach { it.close() }
        dominoMaterials.clear()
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
        if (!isBuilding) return false
        // Snap to the surface under the picked point, so a pinch on the side of a table edge or
        // on a domino still lands on top of the furniture.
        val snapped = surfaceBelow(point.x, point.z, point.y + RunPlan.DROP_CLEARANCE)
        if (snapped == null || snapped.normal.y < MIN_FLATNESS) {
            Log.i(TAG, "spot rejected: no flat surface under $point")
            return false
        }
        if (!plan.add(snapped.point)) return false
        rebuild()
        Log.i(TAG, "spot ${plan.waypoints.size} at ${snapped.point}: ${dominoes.size} dominoes")
        return true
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
        return dominoes.size
    }

    /** Takes back the most recent spot. */
    fun undo(): Boolean {
        if (!isBuilding || !plan.undo()) return false
        rebuild()
        return true
    }

    /** Removes everything the player has built. */
    fun clear() {
        plan.clear()
        rebuild()
    }

    /** Puts every piece back where it was built. */
    fun reset() {
        val started = System.nanoTime()
        clearPieces()
        syncPieces()
        Log.i(TAG, "reset ${dominoes.size} dominoes in ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    /** Starts the chain reaction by tipping the first domino toward the second. */
    fun go() {
        if (phase != RunPhase.READY || dominoes.isEmpty()) return
        val first = dominoes.first()
        val yaw = Math.toRadians(layout.first().yawDegrees.toDouble())
        val forward = Vec3(sin(yaw).toFloat(), 0f, cos(yaw).toFloat())
        val axis = Vec3.UP.cross(forward) // spinning about this axis tips the top toward `forward`
        first.components.set(
            PhysicsVelocityComponent().apply {
                linearVelocity = (forward * PUSH_SPEED).toVector3()
                angularVelocity = (axis * PUSH_SPIN).toVector3()
            }
        )
        setMarkersVisible(false)
        phase = RunPhase.RUNNING
        runSeconds = 0f
        lastFallen = 0
        secondsSinceProgress = 0f
        sampleTimer = 0f
        Log.i(TAG, "go: pushing domino 0 of ${dominoes.size} (${fallenCount()} already down)")
    }

    /** How many dominoes are lying down (tilted more than about 45 degrees). */
    fun fallenCount(): Int =
        dominoes.count { domino ->
            val rotation = domino.components[TransformComponent::class.java]?.quaternion
            rotation != null && rotation.rotateVector(Vector3(0f, 1f, 0f)).y < 0.7f
        }

    private fun tick(deltaSeconds: Float) {
        if (phase != RunPhase.RUNNING) return
        runSeconds += deltaSeconds
        secondsSinceProgress += deltaSeconds
        sampleTimer += deltaSeconds
        if (sampleTimer < SAMPLE_INTERVAL) return
        sampleTimer = 0f
        val fallen = fallenCount()
        if (fallen != lastFallen) {
            lastFallen = fallen
            secondsSinceProgress = 0f
        }
        if (fallen == dominoes.size || secondsSinceProgress > SETTLE_SECONDS) {
            phase = RunPhase.SETTLED
            Log.i(
                TAG,
                "settled: $fallen of ${dominoes.size} fell in " +
                    "${"%.2f".format(runSeconds - secondsSinceProgress)} s",
            )
        }
    }

    /** Works out where dominoes stand for the current plan, then stands them up. */
    private fun rebuild() {
        val started = System.nanoTime()
        layout = plan.dominoDrops().mapNotNull { drop -> standingPlace(drop) }
        syncPieces()
        Log.i(TAG, "rebuilt ${dominoes.size} dominoes in ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    /**
     * Where the domino for [drop] can actually stand, or null when there is no good place.
     *
     * A domino that straddles a step (the edge of a rug, a book on a table) starts tilted and
     * knocks the whole line over before the player presses Go. So the whole footprint has to rest
     * at one height; if it does not, the domino is nudged a little along the line to find a spot
     * where it does.
     */
    private fun standingPlace(drop: DominoDrop): DominoPose? {
        val yaw = Math.toRadians(drop.yawDegrees.toDouble())
        val forwardX = sin(yaw).toFloat()
        val forwardZ = cos(yaw).toFloat()
        for (nudge in NUDGES) {
            val x = drop.x + forwardX * nudge
            val z = drop.z + forwardZ * nudge
            val height = levelHeightUnder(x, z, forwardX, forwardZ, drop.fromHeight) ?: continue
            return DominoPose(Vec3(x, height, z), drop.yawDegrees)
        }
        return null
    }

    /**
     * The height of the surface under a domino footprint centred at ([x], [z]), or null when the
     * footprint is not flat and level there. Checks the centre and the two ends of the long side,
     * which is the direction a domino can rock in.
     */
    private fun levelHeightUnder(
        x: Float,
        z: Float,
        forwardX: Float,
        forwardZ: Float,
        fromHeight: Float,
    ): Float? {
        val centre = surfaceBelow(x, z, fromHeight) ?: return null
        if (centre.normal.y < MIN_FLATNESS) return null
        // The long side of the footprint runs across the line: perpendicular to `forward`.
        val half = DominoSpec.WIDTH / 2f
        val sideX = forwardZ * half
        val sideZ = -forwardX * half
        for (sign in SIDES) {
            val edge = surfaceBelow(x + sideX * sign, z + sideZ * sign, fromHeight) ?: return null
            if (edge.normal.y < MIN_FLATNESS) return null
            if (kotlin.math.abs(edge.point.y - centre.point.y) > MAX_STEP_UNDER_FOOTPRINT) return null
        }
        return centre.point.y
    }

    /**
     * Makes the standing dominoes match [layout], touching as few as possible: pieces at the
     * start of the line that have not changed are left alone, so extending a line only stands
     * up the new part.
     */
    private fun syncPieces() {
        var keep = 0
        while (keep < standing.size && keep < layout.size && standing[keep] == layout[keep]) keep++
        for (i in dominoes.lastIndex downTo keep) {
            dominoes.removeAt(i).destroy()
            standing.removeAt(i)
        }
        for (i in keep until layout.size) standUp(i, layout[i])
        refreshMarkers()
        phase = if (dominoes.isEmpty()) RunPhase.EMPTY else RunPhase.READY
        runSeconds = 0f
    }

    private fun standUp(index: Int, pose: DominoPose) {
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
                PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                    setBaseColor(Color4(color.r, color.g, color.b, 1f))
                    setRoughness(0.45f)
                    setMetallic(0f)
                    toGlobal()
                }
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

        val domino = ModelEntity(mesh, material)
        domino.setName("$DOMINO_PREFIX$index")
        domino.components[TransformComponent::class.java]?.apply {
            setPosition(
                Vector3(pose.base.x, pose.base.y + DominoSpec.HEIGHT / 2f + REST_GAP, pose.base.z)
            )
            setEulerAngles(EulerAngles(0f, pose.yawDegrees, 0f))
        }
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
        piecesRoot.addChild(domino)
        dominoes.add(domino)
        standing.add(pose)
        shape.close()
        surface.close()
    }

    private fun clearPieces() {
        dominoes.forEach { it.destroy() }
        dominoes.clear()
        standing.clear()
    }

    /**
     * Small glowing discs on the surface: green where the line starts, white where the next
     * pinch will continue from. They have no collider, so they never affect the run or block a pinch.
     */
    private fun refreshMarkers() {
        clearMarkers()
        val points = plan.waypoints
        if (points.isEmpty()) return
        addMarker(points.first(), Color4(0.25f, 1f, 0.55f, 1f))
        if (points.size > 1) addMarker(points.last(), Color4(1f, 1f, 1f, 1f))
    }

    private fun addMarker(at: Vec3, color: Color4) {
        val mesh = MeshResource.createCylinder(MARKER_HEIGHT, MARKER_RADIUS)
        val material = UnlitMaterial.create().apply { setBaseColor(color) }
        val marker = ModelEntity(mesh, material)
        marker.setName("marker")
        marker.components[TransformComponent::class.java]?.setPosition(
            Vector3(at.x, at.y + MARKER_HEIGHT / 2f + 0.001f, at.z)
        )
        markersRoot.addChild(marker)
        markers.add(marker)
        mesh.close()
        material.close()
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

        /** Height the downward probe starts from by default; above head height, below most ceilings. */
        const val PROBE_HEIGHT = 2.4f

        /** A surface counts as flat enough to stand a domino on when its normal is this close to up. */
        const val MIN_FLATNESS = 0.97f

        /** Dominoes start a hair above the surface so they settle instead of starting interpenetrated. */
        const val REST_GAP = 0.001f

        /** Largest height difference tolerated under one domino, in metres. */
        const val MAX_STEP_UNDER_FOOTPRINT = 0.002f

        /** Offsets along the line, in metres, tried in order when a domino cannot stand where planned. */
        val NUDGES = floatArrayOf(0f, 0.012f, -0.012f, 0.024f, -0.024f)
        val SIDES = floatArrayOf(-1f, 1f)

        const val MARKER_RADIUS = 0.022f
        const val MARKER_HEIGHT = 0.004f

        const val PUSH_SPEED = 0.25f // m/s
        const val PUSH_SPIN = 6f // rad/s
        const val SAMPLE_INTERVAL = 0.1f
        const val SETTLE_SECONDS = 1.5f
    }
}

internal fun Vector3.toVec3() = Vec3(x, y, z)

internal fun Vec3.toVector3() = Vector3(x, y, z)
