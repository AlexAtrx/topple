package com.toppleroom.app.core

/**
 * Where the board goes that the game brings when the player keeps their room to themselves: a
 * flat top to build on, floating in front of them at about table height, its long side across
 * their view.
 *
 * @property centre the middle of its top.
 * @property ahead the level direction from the player across the board, a unit vector.
 */
data class BoardPlace(val centre: Vec3, val ahead: Vec3) {
    /** Across the player's view, toward their right. */
    val across: Vec3
        get() = Vec3(-ahead.z, 0f, ahead.x)

    /** The turn about the upright axis, in degrees, that lays a box's depth along [ahead]. */
    val yawDegrees: Float
        get() = DominoPath.headingDegrees(Vec3.ZERO, ahead)

    /** The corners of its top, in order around it: near left, near right, far right, far left. */
    val corners: List<Vec3>
        get() {
            val halfAcross = across * (WIDTH / 2f)
            val halfAhead = ahead * (DEPTH / 2f)
            return listOf(
                centre - halfAhead - halfAcross,
                centre - halfAhead + halfAcross,
                centre + halfAhead + halfAcross,
                centre + halfAhead - halfAcross,
            )
        }

    /** Its top, as a surface to build on. */
    fun surface(): LevelSurface = LevelSurface(SurfaceKind.BOARD, corners, ID)

    companion object {
        /** The board's name among surfaces, in place of the headset's id for a recognised one. */
        const val ID = "board"

        /** Its size in metres: across the player's view, and away from them. */
        const val WIDTH = 1.0f
        const val DEPTH = 0.6f

        /**
         * How far in front of the eyes its middle is, and how far below them its top is, in
         * metres. Looking down at a little over 40 degrees, the whole board is in view; the
         * control panel, which rests 18 degrees below the eyes, stays clear above its far edge.
         */
        const val AHEAD = 0.7f
        const val BELOW_EYES = 0.65f

        /** The board for a player at [view], in front of them, wherever they are looking. */
        fun inFrontOf(view: Viewpoint): BoardPlace {
            val level = view.levelAhead
            val middle = view.position + level * AHEAD
            return BoardPlace(Vec3(middle.x, view.position.y - BELOW_EYES, middle.z), level)
        }
    }
}
