package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.RigidBodyComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.Directivity
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.simulation.CollisionDetectionMode
import com.pico.spatial.core.ecs.simulation.CollisionInfoDetailLevel
import com.pico.spatial.core.ecs.simulation.CollisionResponseMode
import com.pico.spatial.core.ecs.simulation.MassProperties
import com.pico.spatial.core.ecs.simulation.RigidBodyMode
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.Plank
import com.toppleroom.app.core.ShadowPatch
import com.toppleroom.app.core.Slide
import com.toppleroom.app.core.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * The chutes of the current line, built as [Slide] lays them out, and the ball on each.
 *
 * A chute is one static body made of boxes, its boards and rails, with a visible box for each.
 * It is on its own collision layer, so that looking for the room's surfaces goes through it.
 * The ball is a dynamic body like a domino, with a face of its own and a shadow.
 */
internal class Chutes(private val parent: Entity, private val shadows: ContactShadows) {
    private class Built(val slide: Slide, val chute: Entity, val shadow: ContactShadows.Shadow) {
        var ball: Entity? = null
        var ballShadow: ContactShadows.Shadow? = null

        /** Where the ball was last frame, and how fast it has been going, in metres a second. */
        var lastAt: Vec3? = null
        var speed = 0f

        /**
         * Speed is measured over at least [SPEED_WINDOW] seconds: over one short frame, a ball at
         * rest jiggling by a fraction of a millimetre seemed to roll.
         */
        var windowFrom: Vec3? = null
        var window = 0f

        /** The rumble of the ball on the boards, while it rolls down them. */
        var rumble: AudioPlayerController? = null
        var rumbling = false
        var fastest = 0f
    }

    private val built = ArrayList<Built>()
    private var box: MeshResource? = null
    private var sphere: MeshResource? = null
    private var wood: PhysicallyBasedMaterial? = null
    private var rail: PhysicallyBasedMaterial? = null
    private var paint: PhysicallyBasedMaterial? = null
    private var ballMass: MassProperties? = null
    private var rolling: AudioResource? = null
    private var silent = false

    val count: Int
        get() = built.size

    /** The chutes as laid out now. */
    val slides: List<Slide>
        get() = built.map { it.slide }

    /**
     * True when a ball is on its way: rolling down its chute toward the first domino on the
     * floor. Once past that, a ball rolling on across the room is no longer part of the run.
     */
    fun anyRolling(): Boolean =
        built.any { b ->
            val at = b.lastAt ?: return@any false
            val along = (at.x - b.slide.edge.x) * b.slide.heading.x + (at.z - b.slide.edge.z) * b.slide.heading.z
            b.speed > ROLLING && along < b.slide.catcherAlong + PAST_THE_CATCHER
        }

    /** The fastest a ball is going now, in metres a second. */
    val fastest: Float
        get() = built.maxOfOrNull { it.speed } ?: 0f

    /** Makes the chutes match [slides]: those already built stay, the rest are built or taken away. */
    fun sync(slides: List<Slide>) {
        val started = System.nanoTime()
        for (b in built.filter { it.slide !in slides }) remove(b)
        built.removeAll { it.slide !in slides }
        for (slide in slides) if (built.none { it.slide == slide }) build(slide)
        built.sortBy { slides.indexOf(it.slide) }
        if (System.nanoTime() - started > 1_000_000L) {
            Log.i(TAG, "chutes: ${built.size}, built in ${(System.nanoTime() - started) / 1_000_000} ms")
        }
    }

    /** Puts every ball back on its landing, at rest. */
    fun resetBalls() {
        built.forEachIndexed { i, b ->
            runCatching { b.rumble?.close() }
            b.rumble = null
            b.rumbling = false
            b.ball?.destroy()
            val ball = makeBall(b.slide, i)
            b.ball = ball
            b.rumble = rumbleFor(ball)
            b.lastAt = null
            b.windowFrom = null
            b.window = 0f
            b.speed = 0f
            if (b.ballShadow == null) b.ballShadow = shadows.make()
        }
    }

    /**
     * Call every frame: notes how fast each ball goes, and keeps its shadow under it, on what
     * [below] finds under a point.
     */
    fun onFrame(deltaSeconds: Float, below: (Vec3) -> SurfaceHit?) {
        for (b in built) {
            val ball = b.ball ?: continue
            val shadow = b.ballShadow ?: continue
            val at = ball.components[TransformComponent::class.java]?.position?.toVec3() ?: continue
            val before = b.lastAt
            b.lastAt = at
            val from = b.windowFrom
            if (from == null) {
                b.windowFrom = at
                b.window = 0f
            } else {
                b.window += deltaSeconds
                if (b.window >= SPEED_WINDOW) {
                    b.speed = (at - from).length / b.window
                    b.windowFrom = at
                    b.window = 0f
                }
            }
            rumble(b, at)
            if (before != null && (at - before).length < STILL) continue
            val ground = below(at)
            // On the slope a level shadow would sink into the boards: none there, the ball is quick.
            if (ground == null || ground.normal.y < LEVEL) {
                shadow.hide()
                continue
            }
            shadow.place(
                ShadowPatch.under(at, RIGHT, Vec3.UP, FORWARD, Slide.BALL_RADIUS, Slide.BALL_RADIUS, Slide.BALL_RADIUS, ground.point.y)
            )
        }
    }

    /**
     * Plays the ball's rumble while it rolls along its chute, louder and a little higher the
     * faster it goes, and stops it when the ball leaves the boards or stops.
     */
    private fun rumble(b: Built, at: Vec3) {
        val player = b.rumble ?: return
        val along = (at.x - b.slide.edge.x) * b.slide.heading.x + (at.z - b.slide.edge.z) * b.slide.heading.z
        val onTheBoards = along > b.slide.landingStart && along < b.slide.runOutEnd + Slide.BALL_RADIUS
        val loud = (b.speed / FULL_RUMBLE).coerceIn(0f, 1f)
        runCatching {
                if (onTheBoards && b.speed > RUMBLES) {
                    player.setVolume(QUIET_RUMBLE + (1f - QUIET_RUMBLE) * loud)
                    player.setPlaybackSpeed(0.8f + 0.5f * loud)
                    if (!b.rumbling) {
                        player.setLoop(true)
                        b.rumbling = true
                        b.fastest = 0f
                        Log.i(TAG, "ball rolling, rumble ${if (player.play()) "started" else "FAILED"}")
                    }
                    b.fastest = maxOf(b.fastest, b.speed)
                } else if (b.rumbling) {
                    player.stop()
                    b.rumbling = false
                    Log.i(TAG, "ball off the chute ${"%.2f".format(along - b.slide.runOutEnd)} m past its end, at most ${"%.2f".format(b.fastest)} m/s, rumble stopped")
                }
            }
            .onFailure { Log.w(TAG, "the ball's rumble failed", it) }
    }

    /** True when [name] is a ball's. */
    fun isBall(name: String) = name.startsWith(BALL_PREFIX)

    fun dispose() {
        built.forEach { remove(it) }
        built.clear()
        listOf(box, sphere).forEach { runCatching { it?.close() } }
        runCatching { rolling?.close() }
        rolling = null
        listOf(wood, rail, paint).forEach { runCatching { it?.close() } }
        box = null
        sphere = null
        wood = null
        rail = null
        paint = null
    }

    private fun remove(b: Built) {
        runCatching { b.rumble?.close() }
        b.rumble = null
        b.chute.destroy()
        b.ball?.destroy()
        b.shadow.remove()
        b.ballShadow?.remove()
    }

    private fun build(slide: Slide) {
        val chute = Entity()
        chute.setName("chute")
        chute.components.set(TransformComponent())
        val unit = box ?: MeshResource.createBox(Vector3(1f, 1f, 1f), 0f).also { it.toGlobal(); box = it }
        val board = wood ?: RoomLook.solidPbr(Color4(0.86f, 0.68f, 0.46f, 1f), roughness = 0.7f, metallic = 0f).also { it.toGlobal(); wood = it }
        val side = rail ?: RoomLook.solidPbr(Color4(0.62f, 0.42f, 0.26f, 1f), roughness = 0.6f, metallic = 0f).also { it.toGlobal(); rail = it }
        val shapes = ArrayList<ShapeResource>()
        slide.planks.forEachIndexed { i, plank ->
            val turn = turnOf(plank)
            val size = Vector3(plank.width, plank.thickness, plank.length)
            val raw = ShapeResource.createBox(size)
            val placed = raw.offsetByTranslationAndRotation(turn, plank.centre.toVector3())
            if (placed !== raw) raw.close()
            shapes.add(placed)
            // Every third box is a board, the two after it its rails.
            val face = ModelEntity(unit, if (i % 3 == 0) board else side)
            face.components[TransformComponent::class.java]?.apply {
                setPosition(plank.centre.toVector3())
                setQuaternion(turn)
                setScaleVector(size)
            }
            chute.addChild(face)
        }
        val surface = PhysicsMaterialResource(0.6f, 0.5f, 0.05f)
        // No RigidBodyComponent: a collider without one is static.
        chute.components.set(
            CollisionComponent(shapes, surface, CollisionResponseMode.COLLIDER_FULL, Layers.CHUTE_FILTER, CollisionInfoDetailLevel.BRIEF)
        )
        shapes.forEach { it.close() }
        surface.close()
        parent.addChild(chute)
        // The chute's shadow on the floor under it, from below the edge to the end of the run-out.
        val shadow = shadows.make()
        shadow.place(
            ShadowPatch(
                slide.at(slide.runOutEnd / 2f, slide.bottom),
                slide.heading,
                slide.runOutEnd,
                Slide.WIDTH,
                CHUTE_SHADOW,
            )
        )
        built.add(Built(slide, chute, shadow))
        Log.i(TAG, "chute from ${slide.edge} down ${"%.2f".format(slide.top - slide.bottom)} m, ${"%.2f".format(slide.runOutEnd)} m out")
    }

    /** A player for the rolling sound, heard from where [ball] is; null when there is no sound. */
    private fun rumbleFor(ball: Entity): AudioPlayerController? {
        if (silent) return null
        return runCatching {
                // A recording is released with its last player unless it is made global.
                val sound = rolling ?: AudioResource.load("roll", "asset://audio/roll.wav", LoadType.FROM_ASSETS).apply { toGlobal() }.also { rolling = it }
                ball.components.set(ObjectAudioComponent(1f, Directivity(0f, 0f), DistanceAttenuationMode.FIXED, 0.2f))
                ball.prepareAudio(sound)
            }
            .onFailure {
                silent = true
                Log.w(TAG, "the ball has no sound", it)
            }
            .getOrNull()
    }

    private fun makeBall(slide: Slide, index: Int): Entity {
        val ball = Entity()
        ball.setName("$BALL_PREFIX$index")
        ball.components.set(TransformComponent(slide.ball.toVector3(), EulerAngles(0f, 0f, 0f), Vector3(1f, 1f, 1f)))
        val shape = ShapeResource.createSphere(Slide.BALL_RADIUS)
        val surface = PhysicsMaterialResource(BALL_GRIP, BALL_GRIP, BALL_BOUNCE)
        ball.components.set(
            CollisionComponent(listOf(shape), surface, CollisionResponseMode.COLLIDER_FULL, Layers.PIECE_FILTER, CollisionInfoDetailLevel.BRIEF)
        )
        // generateByShapesAndDensity closes the shapes it is given: it gets one of its own.
        val mass = ballMass ?: MassProperties.generateByShapesAndDensity(listOf(ShapeResource.createSphere(Slide.BALL_RADIUS)), BALL_DENSITY).also { ballMass = it }
        ball.components.set(
            RigidBodyComponent(MassProperties(mass), RigidBodyMode.DYNAMIC).apply {
                angularDamping = BALL_SPIN_DAMPING
                linearDamping = BALL_DAMPING
                // Fast enough at the bottom to pass right through a domino between two steps.
                collisionDetectionMode = CollisionDetectionMode.CONTINUOUS_DYNAMIC
            }
        )
        val ballMesh = sphere ?: MeshResource.createSphere(Slide.BALL_RADIUS).also { it.toGlobal(); sphere = it }
        val ballPaint = paint ?: RoomLook.solidPbr(Color4(0.16f, 0.48f, 0.95f, 1f), roughness = 0.25f, metallic = 0.1f).also { it.toGlobal(); paint = it }
        ball.addChild(ModelEntity(ballMesh, ballPaint))
        parent.addChild(ball)
        shape.close()
        surface.close()
        return ball
    }

    private companion object {
        const val TAG = "Topple.World"
        const val BALL_PREFIX = "ball_"

        /** A light wooden ball, in kilograms per cubic metre. */
        const val BALL_DENSITY = 350f
        const val BALL_GRIP = 0.6f
        const val BALL_BOUNCE = 0.05f
        const val BALL_SPIN_DAMPING = 0.3f
        const val BALL_DAMPING = 0.05f

        /** Below this speed, in metres a second, the ball is quiet; at [FULL_RUMBLE] it is as loud as it gets, from [QUIET_RUMBLE]. */
        const val RUMBLES = 0.12f
        const val FULL_RUMBLE = 2.2f
        const val QUIET_RUMBLE = 0.25f

        /** The shortest time a ball's speed is measured over, in seconds. */
        const val SPEED_WINDOW = 0.05f

        /** A ball slower than this, in metres a second, is at rest. */
        const val ROLLING = 0.03f

        /** How far past the catcher a ball still counts as the run going on, in metres. */
        const val PAST_THE_CATCHER = 0.15f

        /** A ball that moved less than this since the last frame, in metres, keeps its shadow where it is. */
        const val STILL = 0.0005f

        /** How dark the chute's shadow is, as a share of a domino's. */
        const val CHUTE_SHADOW = 0.6f

        /** A surface whose normal is this close to straight up is level enough for a ball's shadow. */
        const val LEVEL = 0.97f

        val RIGHT = Vec3(1f, 0f, 0f)
        val FORWARD = Vec3(0f, 0f, 1f)

        /** Turned about the upright to the plank's heading, then tipped nose down by its pitch. */
        fun turnOf(plank: Plank): Quat {
            val yaw = Math.toRadians(plank.yawDegrees.toDouble())
            val pitch = Math.toRadians(plank.pitchDegrees.toDouble())
            val cy = cos(yaw / 2).toFloat()
            val sy = sin(yaw / 2).toFloat()
            val cp = cos(pitch / 2).toFloat()
            val sp = sin(pitch / 2).toFloat()
            return Quat(cy * sp, sy * cp, -sy * sp, cy * cp)
        }
    }
}
