package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.Directivity
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.Vec3
import kotlin.random.Random

/**
 * The clack of one domino hitting the next, heard from where it happened.
 *
 * A run makes a dozen or more of these a second, so a handful of invisible sound sources is made
 * once and used in turn: each is moved to the place of the hit and plays its recording again.
 * Three slightly different recordings and a small random change of speed keep the run from
 * sounding like a machine.
 */
internal class ClackSounds(private val parent: Entity) {
    private class Voice(val entity: Entity, val player: AudioPlayerController)

    private val recordings = ArrayList<AudioResource>()
    private val voices = ArrayList<Voice>()
    private var next = 0
    private var sinceLast = 0f
    private var failed = false

    /** Call every frame, so that hits arriving in the same instant do not all sound at once. */
    fun onFrame(deltaSeconds: Float) {
        sinceLast += deltaSeconds
    }

    /** How many clacks the sound system has accepted, for scripted tests. */
    var played = 0
        private set

    /** Plays a clack at [at]. [strength] runs from 0 for a touch to 1 for a hard knock. */
    fun clack(at: Vec3, strength: Float) {
        if (sinceLast < SHORTEST_GAP || !ready()) return
        sinceLast = 0f
        val recording = next % RECORDINGS + 1
        val voice = voices[next]
        next = (next + 1) % voices.size
        runCatching {
                val volume = QUIETEST + (1f - QUIETEST) * strength.coerceIn(0f, 1f)
                val speed = 1f + (Random.nextFloat() - 0.5f) * SPEED_SPREAD
                voice.entity.components[TransformComponent::class.java]?.setPosition(Vector3(at.x, at.y, at.z))
                voice.player.stop()
                voice.player.setVolume(volume)
                voice.player.setPlaybackSpeed(speed)
                if (voice.player.play()) {
                    played++
                    Log.i(TAG, "clack $recording volume ${"%.2f".format(volume)} speed ${"%.3f".format(speed)}")
                }
            }
            .onFailure { Log.w(TAG, "a clack did not play", it) }
    }

    fun dispose() {
        voices.forEach {
            runCatching { it.player.close() }
            it.entity.destroy()
        }
        voices.clear()
        recordings.forEach { runCatching { it.close() } }
        recordings.clear()
    }

    /** Loads the recordings and makes the sound sources the first time one is needed. */
    private fun ready(): Boolean {
        if (voices.isNotEmpty()) return true
        if (failed) return false
        runCatching {
                for (n in 1..RECORDINGS) {
                    // toGlobal: a recording nobody is playing would otherwise be released.
                    recordings.add(
                        AudioResource.load("clack$n", "asset://audio/clack$n.wav", LoadType.FROM_ASSETS).apply { toGlobal() }
                    )
                }
                for (i in 0 until VOICES) {
                    val entity = Entity()
                    entity.setName("clack")
                    entity.components.set(TransformComponent())
                    entity.components.set(
                        ObjectAudioComponent(1f, Directivity(0f, 0f), DistanceAttenuationMode.FIXED, 0.2f)
                    )
                    parent.addChild(entity)
                    voices.add(Voice(entity, entity.prepareAudio(recordings[i % recordings.size])))
                }
            }
            .onFailure {
                failed = true
                Log.w(TAG, "the dominoes have no sound", it)
                dispose()
            }
        return voices.isNotEmpty()
    }

    private companion object {
        const val TAG = "Topple.Sound"
        const val RECORDINGS = 3
        const val VOICES = 8

        /** Hits closer together than this, in seconds, are heard as one. */
        const val SHORTEST_GAP = 0.02f

        /** How loud the softest clack is, against 1 for the hardest. */
        const val QUIETEST = 0.7f

        /** How far the playing speed strays from normal, as a fraction of it. */
        const val SPEED_SPREAD = 0.16f
    }
}
