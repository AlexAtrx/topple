package com.toppleroom.app.debug

import com.toppleroom.app.world.ToppleWorld
import kotlin.math.abs
import kotlin.math.roundToInt

/** A square patch of clear, level floor: centre, side length and height, in stage metres. */
data class FlatArea(val centreX: Float, val centreZ: Float, val side: Float, val height: Float)

/**
 * Finds the largest square of clear floor near the player.
 *
 * The stage's origin depends on where the player stood when the app started, so scripted tests
 * cannot use fixed coordinates. They ask for a clear patch instead and place things relative to it.
 */
object FlatAreaFinder {
    private const val STEP = 0.1f
    private const val HALF_RANGE = 3f
    private const val LEVEL_TOLERANCE = 0.006f

    fun largestSquare(world: ToppleWorld): FlatArea? {
        val cells = (2 * HALF_RANGE / STEP).roundToInt() + 1
        val heights = Array(cells) { FloatArray(cells) { Float.NaN } }
        for (i in 0 until cells) {
            for (j in 0 until cells) {
                val hit = world.surfaceBelow(-HALF_RANGE + i * STEP, -HALF_RANGE + j * STEP) ?: continue
                if (hit.normal.y > 0.97f) heights[i][j] = hit.point.y
            }
        }
        // The floor is the level that the most cells share.
        val floor =
            heights
                .flatMap { row -> row.filter { !it.isNaN() } }
                .groupingBy { (it * 100f).roundToInt() }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                ?.let { it / 100f } ?: return null
        val level = { i: Int, j: Int -> !heights[i][j].isNaN() && abs(heights[i][j] - floor) < LEVEL_TOLERANCE + 0.005f }

        // Classic largest-square dynamic programme over the grid.
        val size = Array(cells) { IntArray(cells) }
        var best = 0
        var bestI = 0
        var bestJ = 0
        for (i in 0 until cells) {
            for (j in 0 until cells) {
                if (!level(i, j)) continue
                size[i][j] =
                    if (i == 0 || j == 0) 1
                    else 1 + minOf(size[i - 1][j], size[i][j - 1], size[i - 1][j - 1])
                if (size[i][j] > best) {
                    best = size[i][j]
                    bestI = i
                    bestJ = j
                }
            }
        }
        if (best < 4) return null
        val side = (best - 1) * STEP
        val maxX = -HALF_RANGE + bestI * STEP
        val maxZ = -HALF_RANGE + bestJ * STEP
        val centreX = maxX - side / 2f
        val centreZ = maxZ - side / 2f
        return FlatArea(centreX, centreZ, side, heights[bestI][bestJ])
    }
}
