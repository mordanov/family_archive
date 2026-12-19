package com.familyarchive.tv.viewer

/**
 * Zoom of a PDF page. [panX]/[panY] = how far the view is moved from the centre, as a fraction of the screen
 * (+ = right/down), always inside what the scaled page covers. While [panning], the arrows move the page.
 */
data class PdfZoom(val level: Int = 0, val panX: Float = 0f, val panY: Float = 0f, val panning: Boolean = false) {
    val scale: Float get() = LEVELS[level]
    val zoomed: Boolean get() = level > 0
    private val limit: Float get() = (scale - 1f) / 2f

    fun zoomIn() = if (level < LEVELS.lastIndex) copy(level = level + 1).clamped() else this
    fun zoomOut() = if (level > 1) copy(level = level - 1).clamped() else PdfZoom()
    fun togglePan() = if (zoomed) copy(panning = !panning) else this
    fun pan(dx: Float, dy: Float) = if (zoomed) copy(panX = panX + dx, panY = panY + dy).clamped() else this

    /** Another page: same zoom, centred, arrows turn pages again. */
    fun newPage() = copy(panX = 0f, panY = 0f, panning = false)

    private fun clamped() = copy(panX = panX.coerceIn(-limit, limit), panY = panY.coerceIn(-limit, limit))

    companion object {
        val LEVELS = floatArrayOf(1f, 1.5f, 2f, 3f, 4f)
        const val PAN_STEP = 0.15f
    }
}
