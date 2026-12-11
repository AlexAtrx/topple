package com.toppleroom.app.core

import kotlin.math.abs

/** Linear RGB colour with components in 0..1. */
data class Rgb(val r: Float, val g: Float, val b: Float)

object Palette {
    /**
     * Colour for piece number [index] out of [count] in a run: a rainbow sweep, so the eye can
     * follow the chain reaction as it travels.
     */
    fun runColor(index: Int, count: Int): Rgb {
        val t = if (count <= 1) 0f else index.toFloat() / (count - 1)
        // Sweep from warm red through to violet; stop short of wrapping back to red.
        return hsv(hueDegrees = 5f + t * 280f, saturation = 0.72f, value = 0.95f)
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
