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
import com.pico.spatial.core.ecs.simulation.CollisionCastHitMode
import com.pico.spatial.core.ecs.simulation.CollisionFilter
import com.pico.spatial.core.ecs.simulation.CollisionGroup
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
import com.toppleroom.app.core.DominoPath
import com.toppleroom.app.core.DominoPose
import com.toppleroom.app.core.DominoSpec
import com.toppleroom.app.core.Palette
import com.toppleroom.app.core.Vec3
import kotlin.math.cos
import kotlin.math.sin

/** What the run is doing right now. */
enum class RunPhase {
    /** Nothing has been built yet. */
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

    val room = RoomColliders(roomRoot)

    private var layout: List<DominoPose> = emptyList()
    private val dominoes = ArrayList<Entity>()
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
    }

    /**
     * The first real surface straight below ([x], [z]), in [root] coordinates, or null when
     * nothing scanned lies there. Pieces are ignored so a rebuild lands on the furniture, not on
     * what was standing there before.
     */
    fun surfaceBelow(x: Float, z: Float): SurfaceHit? {
        val scene = root.scene ?: return null
        val hits =
            scene
                .rayCast(
                    Vector3(x, PROBE_HEIGHT, z),
                    Vector3(0f, -1f, 0f),
                    PROBE_HEIGHT + 0.5f,
                    CollisionCastHitMode.ALL,
                    CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL),
                    root,
                )
                .results
        val nearest =
            hits
                .filter { it.entity.getName().startsWith(ROOM_PREFIX) }
                .minByOrNull { it.distance } ?: return null
        return SurfaceHit(nearest.position.toVec3(), nearest.normal.toVec3())
    }

    /**
     * Stands a line of dominoes along [waypoints] (only x and z are used; each domino is dropped
     * onto whatever flat surface lies below it). Replaces any earlier build.
     *
     * @return how many dominoes were placed.
     */
    fun buildDominoLine(waypoints: List<Vec3>): Int {
        val flat = waypoints.map { Vec3(it.x, 0f, it.z) }
        layout =
            DominoPath.layOut(flat).mapNotNull { pose ->
                val hit = surfaceBelow(pose.base.x, pose.base.z) ?: return@mapNotNull null
                if (hit.normal.y < MIN_FLATNESS) return@mapNotNull null
                pose.copy(base = Vec3(pose.base.x, hit.point.y, pose.base.z))
            }
        respawn()
        Log.i(TAG, "built ${dominoes.size} dominoes from ${waypoints.size} waypoints")
        return dominoes.size
    }

    /** Puts every piece back where it was built. */
    fun reset() {
        respawn()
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
        phase = RunPhase.RUNNING
        runSeconds = 0f
        lastFallen = 0
        secondsSinceProgress = 0f
        sampleTimer = 0f
        Log.i(TAG, "go: pushing domino 0 of ${dominoes.size}")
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

    private fun respawn() {
        clearPieces()
        if (layout.isEmpty()) {
            phase = RunPhase.EMPTY
            return
        }
        val size = Vector3(DominoSpec.WIDTH, DominoSpec.HEIGHT, DominoSpec.THICKNESS)
        // generateByShapesAndDensity consumes (closes) the shapes it is given, so it gets a
        // throwaway shape here and the result is copied for each domino.
        val massTemplate =
            MassProperties.generateByShapesAndDensity(
                listOf(ShapeResource.createBox(size)),
                DominoSpec.DENSITY,
            )

        layout.forEachIndexed { index, pose ->
            val mesh = MeshResource.createBox(size, 0.002f)
            val shape = ShapeResource.createBox(size)
            val surface = PhysicsMaterialResource(0.6f, 0.5f, 0.05f)
            val mass = MassProperties(massTemplate)
            val color = Palette.runColor(index, layout.size)
            val material =
                PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                    setBaseColor(Color4(color.r, color.g, color.b, 1f))
                    setRoughness(0.45f)
                    setMetallic(0f)
                }
            val domino = ModelEntity(mesh, material)
            domino.setName("$DOMINO_PREFIX$index")
            domino.components[TransformComponent::class.java]?.apply {
                setPosition(
                    Vector3(
                        pose.base.x,
                        pose.base.y + DominoSpec.HEIGHT / 2f + REST_GAP,
                        pose.base.z,
                    )
                )
                setEulerAngles(EulerAngles(0f, pose.yawDegrees, 0f))
            }
            domino.components.set(
                CollisionComponent(
                    listOf(shape),
                    surface,
                    CollisionResponseMode.COLLIDER_FULL,
                    CollisionFilter.COLLISION_FILTER_DEFAULT,
                    CollisionInfoDetailLevel.BRIEF,
                )
            )
            domino.components.set(RigidBodyComponent(mass, RigidBodyMode.DYNAMIC))
            piecesRoot.addChild(domino)
            dominoes.add(domino)
            material.close()
            mesh.close()
            shape.close()
            surface.close()
        }
        phase = RunPhase.READY
        runSeconds = 0f
    }

    private fun clearPieces() {
        dominoes.forEach { it.destroy() }
        dominoes.clear()
    }

    private companion object {
        const val TAG = "Topple.World"
        const val ROOM_PREFIX = "room_"
        const val DOMINO_PREFIX = "domino_"

        /** Height the downward probe starts from; above head height, below most ceilings. */
        const val PROBE_HEIGHT = 2.4f

        /** A surface counts as flat enough to stand a domino on when its normal is this close to up. */
        const val MIN_FLATNESS = 0.97f

        /** Dominoes start a hair above the surface so they settle instead of starting interpenetrated. */
        const val REST_GAP = 0.001f

        const val PUSH_SPEED = 0.25f // m/s
        const val PUSH_SPIN = 6f // rad/s
        const val SAMPLE_INTERVAL = 0.1f
        const val SETTLE_SECONDS = 1.5f
    }
}

internal fun Vector3.toVec3() = Vec3(x, y, z)

internal fun Vec3.toVector3() = Vector3(x, y, z)
