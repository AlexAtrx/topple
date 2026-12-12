package com.toppleroom.app.world

import android.graphics.Bitmap
import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.toppleroom.app.core.ShadowPatch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Soft shadows on the real surfaces under the pieces, as a ceiling light would cast them.
 * Without one, a domino standing on the floor seems to hover over it.
 *
 * Each shadow is a flat, see-through black patch with blurred edges, lying a hair above the
 * ground and stretched over the [ShadowPatch] it is given. Being see-through, it darkens the
 * real floor under it, and real furniture in front of it hides it like any piece (see
 * [RoomLook]). The SDK's own ground shadows need a visible surface to fall on, so they cannot
 * fall on the real room.
 */
class ContactShadows(private val parent: Entity) {
    private var mesh: MeshResource? = null
    private var material: UnlitMaterial? = null
    private var texture: TextureResource? = null

    /** Whether the shared square was made lying in the XY plane and must be laid down. */
    private var upright = true

    /** One shadow on the ground. */
    inner class Shadow internal constructor(private val entity: Entity) {
        private var opacity = -1f

        /** Lays the shadow over [patch], [grown] (0 to 1) as dark as it will be. */
        fun place(patch: ShadowPatch, grown: Float = 1f) {
            val strength = patch.strength * grown
            show(strength > 0.01f)
            if (strength <= 0.01f) return
            val transform = entity.components[TransformComponent::class.java] ?: return
            transform.setPosition(Vector3(patch.centre.x, patch.centre.y + LIFT, patch.centre.z))
            // Turned about the upright axis so the square's own X runs along the patch's length.
            val yaw = atan2(-patch.lengthwise.z, patch.lengthwise.x)
            val cy = cos(yaw / 2f)
            val sy = sin(yaw / 2f)
            if (upright) {
                // Then laid flat: a quarter turn about X, back toward the player.
                val cl = cos(LAY_FLAT / 2f)
                val sl = sin(LAY_FLAT / 2f)
                transform.setQuaternion(Quat(cy * sl, sy * cl, -sy * sl, cy * cl))
                transform.setScaleVector(Vector3(patch.length + 2 * SOFT, patch.width + 2 * SOFT, 1f))
            } else {
                transform.setQuaternion(Quat(0f, sy, 0f, cy))
                transform.setScaleVector(Vector3(patch.length + 2 * SOFT, 1f, patch.width + 2 * SOFT))
            }
            if (kotlin.math.abs(strength - opacity) > 0.005f) {
                entity.components.set(OpacityControllerComponent(strength))
                opacity = strength
            }
        }

        fun hide() = show(false)

        private fun show(shown: Boolean) {
            entity.components[ModelComponent::class.java]?.let { if (it.isVisible != shown) it.isVisible = shown }
        }

        /** Hides it and keeps it for the next [make]: making one costs more than standing a domino. */
        fun remove() {
            hide()
            opacity = -1f
            spare.add(this)
        }

        internal fun destroy() {
            entity.destroy()
        }
    }

    private val spare = ArrayList<Shadow>()

    /** A shadow, hidden until it is first placed. */
    fun make(): Shadow {
        spare.removeLastOrNull()?.let { return it }
        val entity = Entity()
        entity.setName("shadow")
        entity.components.set(TransformComponent())
        entity.components.set(ModelComponent(sharedMesh(), sharedMaterial()).apply { isVisible = false })
        parent.addChild(entity)
        return Shadow(entity)
    }

    fun dispose() {
        spare.forEach { it.destroy() }
        spare.clear()
        runCatching { mesh?.close() }
        runCatching { material?.close() }
        runCatching { texture?.close() }
        mesh = null
        material = null
        texture = null
    }

    private fun sharedMesh(): MeshResource =
        mesh
            ?: MeshResource.createPlane(1f, 1f).also {
                it.toGlobal()
                mesh = it
                val size = it.getBoundingBox().size
                upright = size.y > size.z
                Log.i(TAG, "shadow square measures $size, so it is ${if (upright) "laid down" else "already lying flat"}")
            }

    private fun sharedMaterial(): UnlitMaterial =
        material
            ?: UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
                it.setBaseColor(Color4(0f, 0f, 0f, 1f))
                it.setBaseColorTexture(sharedTexture())
                it.setOpacity(DARKNESS)
                it.setCullingMode(MaterialCullingMode.NONE)
                // Shadows darken what is there; they must not hide each other or anything else.
                it.setDepthWrite(false)
                it.toGlobal()
                material = it
            }

    private fun sharedTexture(): TextureResource =
        texture
            ?: TextureResource.create(blurredSquare()).also {
                it.toGlobal()
                texture = it
            }

    /**
     * A black square whose see-through edges fade out smoothly: solid in the middle, clear at the
     * rim. Stretched over a shadow's rectangle it gives the shadow soft edges.
     */
    private fun blurredSquare(): Bitmap {
        val pixels = IntArray(TEXTURE_SIZE * TEXTURE_SIZE)
        for (row in 0 until TEXTURE_SIZE) {
            for (column in 0 until TEXTURE_SIZE) {
                val u = (column + 0.5f) / TEXTURE_SIZE * 2f - 1f
                val v = (row + 0.5f) / TEXTURE_SIZE * 2f - 1f
                val alpha = edge(u) * edge(v)
                pixels[row * TEXTURE_SIZE + column] = (alpha * 255f).roundToInt() shl 24
            }
        }
        return Bitmap.createBitmap(pixels, TEXTURE_SIZE, TEXTURE_SIZE, Bitmap.Config.ARGB_8888)
    }

    /** 1 inside [SOLID] of the way from the middle to the rim, easing to 0 at the rim. */
    private fun edge(t: Float): Float {
        val x = ((kotlin.math.abs(t) - SOLID) / (1f - SOLID)).coerceIn(0f, 1f)
        return 1f - x * x * (3f - 2f * x)
    }

    private companion object {
        const val TAG = "Topple.World"

        /** How dark a shadow is where it is darkest, from 0 (none) to 1 (black). */
        const val DARKNESS = 0.65f

        /** How far a shadow reaches past the edge of what casts it, blurring out, in metres. */
        const val SOFT = 0.02f

        /** Height above the ground, in metres, so the shadow is not lost in it. */
        const val LIFT = 0.002f

        const val TEXTURE_SIZE = 64
        const val SOLID = 0.45f

        /** The quarter turn that lays a square made upright flat on the ground, in radians. */
        const val LAY_FLAT = (-Math.PI / 2).toFloat()
    }
}
