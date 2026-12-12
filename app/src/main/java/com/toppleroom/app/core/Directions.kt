package com.toppleroom.app.core

import kotlin.math.abs

/**
 * Words that send the player's eyes to something they cannot see from where they look: "Look
 * down and to your left".
 */
object Directions {
    /**
     * Which way to look to see all of [points], as the start of a sentence, or null when they are
     * all in view already.
     *
     * @param sideways how far right or left of the centre of view still counts as in view, as the
     *   tangent of that angle.
     * @param upward the same above and below the centre.
     */
    fun toward(
        view: Viewpoint,
        points: List<Vec3>,
        sideways: Float = PanelPlacement.VIEW_EDGE_SIDEWAYS,
        upward: Float = PanelPlacement.VIEW_EDGE_UPWARD,
    ): String? {
        val unseen =
            points.filter { point ->
                val seen = view.sees(point)
                seen == null || abs(seen.right) > sideways || abs(seen.up) > upward
            }
        if (unseen.isEmpty()) return null
        val middle = unseen.fold(Vec3.ZERO) { sum, point -> sum + point } * (1f / unseen.size)
        val toward = middle - view.position
        val ahead = toward.dot(view.forward)
        val right = toward.dot(view.right)
        val up = toward.dot(view.up)
        // Well behind: no single glance will find it.
        if (ahead < 0f && abs(right) < -ahead) return "Turn around"
        val depth = maxOf(ahead, abs(right) * 0.2f, 0.05f)
        val side =
            when {
                right / depth > sideways || (ahead <= 0f && right > 0f) -> "to your right"
                right / depth < -sideways || (ahead <= 0f && right < 0f) -> "to your left"
                else -> null
            }
        val height =
            when {
                ahead <= 0f -> null
                up / ahead < -upward -> "down"
                up / ahead > upward -> "up"
                else -> null
            }
        return when {
            height != null && side != null -> "Look $height and $side"
            height != null -> "Look $height"
            side != null -> "Look $side"
            else -> "Look around"
        }
    }
}
