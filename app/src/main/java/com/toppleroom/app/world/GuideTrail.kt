package com.toppleroom.app.world

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.Vec3
import kotlin.math.abs

/**
 * A trail of small dots on the ground from the start of the first challenge to its bell, with a
 * pulse running along it again and again: shows a new player where the dominoes are meant to go.
 * The dots have no collider, so pinches pass through them to the ground.
 */
internal class GuideTrail(private val parent: Entity) {
    private val dots = ArrayList<Entity>()

    // Shared by every dot, and kept, so that showing the trail again costs nothing.
    private var mesh: MeshResource? = null
    private var material: UnlitMaterial? = null
    private var clock = 0f

    val isShown: Boolean
        get() = dots.isNotEmpty()

    /** Lays a dot on each of [points], in order from the start toward the bell. */
    fun show(points: List<Vec3>) {
        hide()
        if (points.isEmpty()) return
        val dotMesh =
            mesh
                ?: MeshResource.createCylinder(DOT_HEIGHT, DOT_RADIUS).also {
                    it.toGlobal()
                    mesh = it
                }
        val dotMaterial =
            material
                ?: UnlitMaterial.create().also {
                    it.setBaseColor(Color4(1f, 0.94f, 0.78f, 1f))
                    it.toGlobal()
                    material = it
                }
        for (point in points) {
            val dot = ModelEntity(dotMesh, dotMaterial)
            dot.setName("guide")
            dot.components[TransformComponent::class.java]?.setPosition(
                Vector3(point.x, point.y + DOT_HEIGHT / 2f + 0.001f, point.z)
            )
            parent.addChild(dot)
            dots.add(dot)
        }
        clock = 0f
    }

    /** Call every frame with the seconds since the last one: moves the pulse along. */
    fun onFrame(deltaSeconds: Float) {
        if (dots.isEmpty()) return
        clock = (clock + deltaSeconds) % PERIOD
        // The pulse runs from the first dot to the last in SWEEP seconds, then the trail rests.
        val front = clock / SWEEP
        val last = (dots.size - 1).coerceAtLeast(1)
        dots.forEachIndexed { i, dot ->
            val lift = (1f - abs(front - i.toFloat() / last) * PULSE_SHARPNESS).coerceAtLeast(0f)
            val size = REST + (PEAK - REST) * lift
            dot.components[TransformComponent::class.java]?.setScaleVector(Vector3(size, 1f + lift, size))
        }
    }

    fun hide() {
        dots.forEach { it.destroy() }
        dots.clear()
    }

    fun dispose() {
        hide()
        mesh?.close()
        mesh = null
        material?.close()
        material = null
    }

    private companion object {
        const val DOT_RADIUS = 0.011f
        const val DOT_HEIGHT = 0.003f

        /** How big a dot is at rest and at the top of the pulse, as a scale. */
        const val REST = 0.75f
        const val PEAK = 1.9f

        /** The pulse takes this long to run the length of the trail, and starts again this often, in seconds. */
        const val SWEEP = 1.3f
        const val PERIOD = 2.0f

        /** How narrow the pulse is: it lifts the dots within a fifth of the trail's length of its front. */
        const val PULSE_SHARPNESS = 5f
    }
}
