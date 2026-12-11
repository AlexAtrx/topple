package com.toppleroom.app.core

/**
 * Where the parts of the control panel are (its buttons, its line of text), in panel pixels with
 * the origin at the top left, as the panel was last laid out.
 */
class PanelParts {
    private class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private val boxes = LinkedHashMap<String, Box>()

    var width = 0f
        private set
    var height = 0f
        private set

    val names: Set<String>
        get() = boxes.keys

    fun resize(width: Float, height: Float) {
        this.width = width
        this.height = height
    }

    fun place(name: String, left: Float, top: Float, right: Float, bottom: Float) {
        boxes[name] = Box(left, top, right, bottom)
    }

    /**
     * The middle of the part called [name] in the coordinates of [PanelFrame.pointAt]: -1 to 1
     * across and -1 to 1 up. Null for an unknown part or before the panel has been laid out.
     */
    fun middleOf(name: String): Pair<Float, Float>? {
        val box = boxes[name] ?: return null
        if (width <= 0f || height <= 0f) return null
        return ((box.left + box.right) / width - 1f) to (1f - (box.top + box.bottom) / height)
    }

    /**
     * The button at ([u], [v]) in the coordinates of [PanelFrame.pointAt], or null when that
     * place is not on a button. A pinch may land up to [slack] pixels outside a button and still
     * count; when two buttons are that close, the nearer one wins.
     *
     * @param buttons the names of the parts that are buttons.
     */
    fun buttonAt(u: Float, v: Float, buttons: Set<String>, slack: Float = 12f): String? {
        if (width <= 0f || height <= 0f) return null
        val x = (u + 1f) / 2f * width
        val y = (1f - v) / 2f * height
        var best: String? = null
        var bestGap = Float.MAX_VALUE
        for ((name, box) in boxes) {
            if (name !in buttons) continue
            val gapX = maxOf(box.left - x, 0f, x - box.right)
            val gapY = maxOf(box.top - y, 0f, y - box.bottom)
            val gap = maxOf(gapX, gapY)
            if (gap <= slack && gap < bestGap) {
                best = name
                bestGap = gap
            }
        }
        return best
    }
}
