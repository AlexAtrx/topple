package com.toppleroom.app.core

/**
 * The soft shadow a box casts on the ground below it when the light comes from straight above,
 * as it mostly does indoors: the rectangle its corners cover seen from above, lying on the ground.
 *
 * @property centre the middle of the shadow, at ground height.
 * @property lengthwise the level direction of the shadow's [length], of unit length.
 * @property length extent along [lengthwise], in metres; [width] is the extent across it.
 * @property strength 1 for a box resting on the ground, less as it is lifted, 0 from
 *   [FADE_HEIGHT] up.
 */
data class ShadowPatch(
    val centre: Vec3,
    val lengthwise: Vec3,
    val length: Float,
    val width: Float,
    val strength: Float,
) {
    companion object {
        /** A box whose lowest corner is this far above the ground, in metres, casts no shadow on it. */
        const val FADE_HEIGHT = 0.3f

        /**
         * The shadow of a box centred at [centre] whose own axes are [right], [up] and [forward]
         * (unit vectors, at right angles), with half-sizes [halfRight], [halfUp] and
         * [halfForward] along them, over level ground at height [ground].
         */
        fun under(
            centre: Vec3,
            right: Vec3,
            up: Vec3,
            forward: Vec3,
            halfRight: Float,
            halfUp: Float,
            halfForward: Float,
            ground: Float,
        ): ShadowPatch {
            // The shadow's length runs along whichever of the box's axes looks longest from above:
            // across a standing domino, along one lying flat.
            val axes = listOf(right to halfRight, up to halfUp, forward to halfForward)
            val (longest, _) = axes.maxBy { (axis, half) -> half * level(axis).length }
            val along = level(longest).normalized()
            val across = Vec3(-along.z, 0f, along.x)

            var minAlong = Float.MAX_VALUE
            var maxAlong = -Float.MAX_VALUE
            var minAcross = Float.MAX_VALUE
            var maxAcross = -Float.MAX_VALUE
            var lowest = Float.MAX_VALUE
            for (a in SIGNS) for (b in SIGNS) for (c in SIGNS) {
                val corner = centre + right * (a * halfRight) + up * (b * halfUp) + forward * (c * halfForward)
                val onAlong = corner.x * along.x + corner.z * along.z
                val onAcross = corner.x * across.x + corner.z * across.z
                minAlong = minOf(minAlong, onAlong)
                maxAlong = maxOf(maxAlong, onAlong)
                minAcross = minOf(minAcross, onAcross)
                maxAcross = maxOf(maxAcross, onAcross)
                lowest = minOf(lowest, corner.y)
            }
            val midAlong = (minAlong + maxAlong) / 2f
            val midAcross = (minAcross + maxAcross) / 2f
            val middle = Vec3(
                along.x * midAlong + across.x * midAcross,
                ground,
                along.z * midAlong + across.z * midAcross,
            )
            val lifted = (lowest - ground).coerceAtLeast(0f)
            return ShadowPatch(
                centre = middle,
                lengthwise = along,
                length = maxAlong - minAlong,
                width = maxAcross - minAcross,
                strength = (1f - lifted / FADE_HEIGHT).coerceIn(0f, 1f),
            )
        }

        private fun level(v: Vec3) = Vec3(v.x, 0f, v.z)

        private val SIGNS = floatArrayOf(-1f, 1f)
    }
}
