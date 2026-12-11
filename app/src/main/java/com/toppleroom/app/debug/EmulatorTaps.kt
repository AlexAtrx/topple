package com.toppleroom.app.debug

import com.toppleroom.app.core.Vec3
import com.toppleroom.app.core.Viewpoint

/**
 * Where to aim `pico-cli emulator input tap` so that the pinch travels toward a point in the room.
 *
 * Measured against the emulator by tapping the floor and reading back where the pinch landed: its
 * line of sight leaves from the left eye, and the tap coordinates 0..1 span the same angle across
 * and up and down, about 80 degrees, whatever the shape of the window or of a screenshot.
 */
object EmulatorTaps {
    /** The tangent covered by the full 0..1 range of a tap coordinate. */
    private const val SPAN = 1.6773f

    /** The tap coordinates (x, y) that send a pinch toward [point], or null when it is behind the player. */
    fun toward(point: Vec3, view: Viewpoint): Pair<Float, Float>? {
        val leftEye = view.copy(position = view.eyes.first())
        val seen = leftEye.sees(point) ?: return null
        return (0.5f + seen.right / SPAN) to (0.5f - seen.up / SPAN)
    }
}
