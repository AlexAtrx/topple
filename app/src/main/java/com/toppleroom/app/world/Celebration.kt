package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.ParticleComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.Directivity
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.particle.ParticleBlendingMode
import com.pico.spatial.core.ecs.particle.ParticleColorVaryingProperty
import com.pico.spatial.core.ecs.particle.ParticleEmitterShape
import com.pico.spatial.core.ecs.particle.ParticleEmitterShapeType
import com.pico.spatial.core.ecs.particle.ParticleFloatVaryingProperty
import com.pico.spatial.core.ecs.particle.ParticleIntVaryingProperty
import com.pico.spatial.core.ecs.particle.ParticleVaryingPropertyType
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.Vec3

/**
 * What happens when the bell rings: a burst of sparks from it, and for a finished challenge a
 * short fanfare a moment later, so that it does not drown the bell.
 */
internal class Celebration(private val parent: Entity) {
    private var sparks: Entity? = null
    private var sparksAge = 0f

    private var fanfare: AudioResource? = null
    private var voice: Entity? = null
    private var player: AudioPlayerController? = null
    private var fanfareIn = -1f

    /** Throws a burst of sparks up from [at]. */
    fun sparkle(at: Vec3) {
        sparks?.destroy()
        sparks =
            runCatching {
                    Entity().apply {
                        setName("sparks")
                        components.set(TransformComponent().apply { setPosition(Vector3(at.x, at.y, at.z)) })
                        components.set(burst())
                        parent.addChild(this)
                    }
                }
                .onFailure { Log.w(TAG, "no sparks", it) }
                .getOrNull()
        sparksAge = 0f
    }

    /** Plays the fanfare from [at], [delaySeconds] from now. */
    fun fanfareSoon(at: Vec3, delaySeconds: Float) {
        runCatching {
                val source =
                    voice
                        ?: Entity().apply {
                            setName("fanfare")
                            components.set(TransformComponent())
                            components.set(ObjectAudioComponent(1f, Directivity(0f, 0f), DistanceAttenuationMode.FIXED, 0.3f))
                            parent.addChild(this)
                            voice = this
                        }
                source.components[TransformComponent::class.java]?.setPosition(Vector3(at.x, at.y, at.z))
                if (player == null) {
                    // toGlobal: a recording nobody is playing would otherwise be released.
                    val recording =
                        fanfare
                            ?: AudioResource.load("win", "asset://audio/win.wav", LoadType.FROM_ASSETS)
                                .apply { toGlobal() }
                                .also { fanfare = it }
                    player = source.prepareAudio(recording)
                }
                fanfareIn = delaySeconds
            }
            .onFailure { Log.w(TAG, "the fanfare could not be made ready", it) }
    }

    /** Call every frame with the seconds since the last one. */
    fun onFrame(deltaSeconds: Float) {
        if (sparks != null) {
            sparksAge += deltaSeconds
            if (sparksAge > SPARKS_SECONDS) {
                sparks?.destroy()
                sparks = null
            }
        }
        if (fanfareIn >= 0f) {
            fanfareIn -= deltaSeconds
            if (fanfareIn < 0f) {
                val tune = player
                val started =
                    runCatching { tune != null && tune.stop().let { tune.play() } }
                        .onFailure { Log.w(TAG, "could not play the fanfare", it) }
                        .getOrDefault(false)
                Log.i(TAG, "fanfare ${if (started) "started" else "FAILED"}")
            }
        }
    }

    fun dispose() {
        sparks?.destroy()
        sparks = null
        runCatching { player?.close() }
        player = null
        voice?.destroy()
        voice = null
        runCatching { fanfare?.close() }
        fanfare = null
    }

    /** One burst of bright sparks thrown upward that arc over and fall. */
    private fun burst(): ParticleComponent =
        ParticleComponent().apply {
            isLoop = false
            isMainSimulationEnabled = true
            emitterShape = ParticleEmitterShape(type = ParticleEmitterShapeType.POINT)
            birthRateFull = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 0f, 0f)
            mainBurstCount = ParticleIntVaryingProperty(ParticleVaryingPropertyType.CONSTANT, SPARKS, SPARKS)
            mainBurstCycles = 1
            mainBurstStartTime = 0f
            mainSimulation.apply {
                maxParticleCount = SPARKS * 2
                // Gold to orange. Large and slow enough to stay about the bell and be seen from
                // across the room: the first try was white specks that flew off in all directions.
                startColor =
                    ParticleColorVaryingProperty(
                        ParticleVaryingPropertyType.RANDOM,
                        Color4(1f, 0.55f, 0.08f, 1f),
                        Color4(1f, 0.9f, 0.35f, 1f),
                    )
                startSize = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.022f, 0.05f)
                startSpeed = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.35f, 1.0f)
                lifetime = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.9f, 1.7f)
                emitSpreadingAngle = 40f
                isMotionEnabled = true
                acceleration = Vector3(0f, -1.6f, 0f)
                material.blendingMode = ParticleBlendingMode.ADDITIVE
            }
            isEmitting = true
        }

    private companion object {
        const val TAG = "Topple.Sound"
        const val SPARKS = 150
        const val SPARKS_SECONDS = 2.5f
    }
}
