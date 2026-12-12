package com.toppleroom.app.core

/**
 * Where the player's head is and which way it faces, in the stage's space.
 *
 * [forward], [right] and [up] are unit vectors at right angles to each other.
 */
data class Viewpoint(val position: Vec3, val forward: Vec3, val right: Vec3, val up: Vec3) {

    /**
     * The level direction the player faces, a unit vector. Looking nearly straight down or up,
     * the way the top of the head points says it instead.
     */
    val levelAhead: Vec3
        get() {
            val flat = Vec3(forward.x, 0f, forward.z)
            if (flat.length > 0.2f) return flat.normalized()
            val fromUp = Vec3(up.x, 0f, up.z) * (if (forward.y < 0f) 1f else -1f)
            return if (fromUp.length > 1e-3f) fromUp.normalized() else Vec3(0f, 0f, -1f)
        }

    /** Roughly where the two eyes are. A pinch follows the line of sight of an eye, not of the head's centre. */
    val eyes: List<Vec3>
        get() = listOf(position - right * HALF_EYE_SPACING, position + right * HALF_EYE_SPACING)

    /**
     * Where [point] appears in the player's view: how far right and how far up of the centre of
     * view it lies, as tangents of those angles (0 is dead ahead, 1 is 45 degrees). Null when the
     * point is beside or behind the player.
     */
    fun sees(point: Vec3): ViewOffset? {
        val toPoint = point - position
        val ahead = toPoint.dot(forward)
        if (ahead < MIN_AHEAD) return null
        return ViewOffset(toPoint.dot(right) / ahead, toPoint.dot(up) / ahead)
    }

    companion object {
        /** Half the distance between a person's eyes, in metres. */
        const val HALF_EYE_SPACING = 0.0325f

        /** Closer in front than this, in metres, counts as beside or behind. */
        private const val MIN_AHEAD = 0.05f
    }
}

/** A place in the player's view, as the tangents of the angles right of and above its centre. */
data class ViewOffset(val right: Float, val up: Float)
