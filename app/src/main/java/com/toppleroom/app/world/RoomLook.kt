package com.toppleroom.app.world

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3

/**
 * Lets real furniture hide the game's pieces where it stands in front of them.
 *
 * Every scanned chunk of the room is also drawn, as an occluder: a copy of its mesh in a
 * material that leaves no colour behind, so the real room still shows, but fills the depth
 * buffer, so a piece drawn after it and further away is not drawn there. Three things about the
 * SDK's drawing decide how (each tried in the emulator, see CLAUDE.md):
 * - Opaque things are drawn before every see-through one, so the pieces use see-through
 *   materials at full opacity ([solidPbr], [solidUnlit]) to be drawn after the occluders.
 * - See-through things are drawn farthest first, by where their entity's origin is. Each
 *   occluder's origin is put [FAR] metres below its chunk, with its mesh raised by as much, so it
 *   is always the farthest thing there is and is drawn first.
 * - Draw order groups do not help: within one, a later member is drawn over an earlier one
 *   whatever their depths.
 */
class RoomLook {
    private val chunks = ArrayList<Entity>()

    /** False to stop real furniture hiding pieces, to compare. */
    var occluding = true
        private set

    /** True to show the occluders as a cyan tint, to check they lie on the room. */
    var xray = false
        private set

    private val hidden: UnlitMaterial = occluderMaterial(Color4(0f, 0f, 0f, 0f))
    private val tinted: UnlitMaterial = occluderMaterial(Color4(0.1f, 0.9f, 1f, 0.35f))

    /**
     * Gives a freshly built room chunk an occluder, drawn from [mesh]. The mesh stays the
     * caller's to close. The occluder is a child of [chunk], so it goes when the chunk goes.
     */
    fun dressChunk(chunk: Entity, mesh: MeshResource) {
        runCatching {
                val flat = mesh.getPositions()
                val raised = ArrayList<Vector3>(flat.size / 3)
                for (i in 0 until flat.size / 3) raised.add(Vector3(flat[3 * i], flat[3 * i + 1] + FAR, flat[3 * i + 2]))
                val copy = MeshResource.createWithMeshModel(MeshModel(raised, mesh.getTriangleIndices().toList()), null, OCCLUDER)
                val occluder = Entity()
                occluder.setName(OCCLUDER)
                occluder.components.set(TransformComponent().apply { setPosition(Vector3(0f, -FAR, 0f)) })
                occluder.components.set(ModelComponent(copy, if (xray) tinted else hidden).apply { isVisible = occluding || xray })
                chunk.addChild(occluder)
                copy.close()
                chunks.removeAll { !it.valid }
                chunks.add(chunk)
            }
            .onFailure { Log.e(TAG, "could not make an occluder for ${chunk.getName()}", it) }
    }

    /** Debug switches: "occlude" on or off, "xray" on or off. */
    fun set(what: String, on: Boolean) {
        when (what) {
            "occlude" -> occluding = on
            "xray" -> xray = on
            else -> return
        }
        chunks.removeAll { !it.valid }
        for (chunk in chunks) {
            val occluder = chunk.getChildren().firstOrNull { it.getName() == OCCLUDER } ?: continue
            val model = occluder.components[ModelComponent::class.java] ?: continue
            if (what == "xray") occluder.components.set(ModelComponent(model.mesh, if (xray) tinted else hidden))
            occluder.components[ModelComponent::class.java]?.isVisible = occluding || xray
        }
        Log.i(TAG, "room look: occlude=$occluding xray=$xray on ${chunks.size} chunks")
    }

    fun dispose() {
        chunks.clear()
        runCatching { hidden.close() }
        runCatching { tinted.close() }
    }

    companion object {
        private const val TAG = "Topple.Room"
        private const val OCCLUDER = "occluder"

        /** How far below its chunk an occluder's own origin sits, in metres. */
        private const val FAR = 200f

        private fun occluderMaterial(color: Color4) =
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(color)
                setOpacity(color.alpha)
                setDepthWrite(true)
                setDepthTest(true)
                toGlobal()
            }

        /**
         * A lit material for a piece that real furniture should be able to hide: fully opaque to
         * look at, but drawn with the see-through things, after the occluders.
         */
        fun solidPbr(color: Color4, roughness: Float, metallic: Float): PhysicallyBasedMaterial =
            PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(color.red, color.green, color.blue, 1f))
                setRoughness(roughness)
                setMetallic(metallic)
            }

        /** The same for a flat-coloured, unlit piece. */
        fun solidUnlit(color: Color4): UnlitMaterial =
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(Color4(color.red, color.green, color.blue, 1f)) }
    }
}
