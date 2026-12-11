package com.toppleroom.app.core

import kotlin.math.abs

/** Linear RGB colour with components in 0..1. */
data class Rgb(val r: Float, val g: Float, val b: Float)

object Palette {
    /** How many pieces it takes for the colours to come back round to the start. */
    const val RUN_PERIOD = 72

    /**
     * Colour for piece number [index] in a run: a rainbow that advances a little with every
     * piece, so the eye can follow the chain reaction as it travels. It depends only on the
     * index, so extending a line never recolours the pieces already standing.
     */
    fun runColor(index: Int): Rgb {
        val step = ((index % RUN_PERIOD) + RUN_PERIOD) % RUN_PERIOD
        return hsv(hueDegrees = step * 360f / RUN_PERIOD, saturation = 0.72f, value = 0.95f)
    }

    /** Standard HSV to RGB. [hueDegrees] wraps; [saturation] and [value] are 0..1. */
    fun hsv(hueDegrees: Float, saturation: Float, value: Float): Rgb {
        val h = ((hueDegrees % 360f) + 360f) % 360f
        val c = value * saturation
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = value - c
        val (r, g, b) =
            when {
                h < 60f -> Triple(c, x, 0f)
                h < 120f -> Triple(x, c, 0f)
                h < 180f -> Triple(0f, c, x)
                h < 240f -> Triple(0f, x, c)
                h < 300f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
        return Rgb(r + m, g + m, b + m)
    }
}
