package com.tarjem.xbox.data.ocr

import kotlinx.serialization.Serializable

/**
 * Normalized (0f..1f) capture rectangle over the Xbox Remote Play video frame.
 * Defaults match typical game subtitle placement (bottom center) and quest/hint box (top left/right).
 */
@Serializable
data class CaptureRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun clamped(): CaptureRegion {
        val l = left.coerceIn(0f, 0.92f)
        val t = top.coerceIn(0f, 0.92f)
        val r = right.coerceIn(l + 0.08f, 1f)
        val b = bottom.coerceIn(t + 0.05f, 1f)
        return CaptureRegion(l, t, r, b)
    }

    companion object {
        val DEFAULT_SUBTITLE = CaptureRegion(left = 0.08f, top = 0.72f, right = 0.92f, bottom = 0.95f)
        val DEFAULT_QUEST = CaptureRegion(left = 0.03f, top = 0.06f, right = 0.36f, bottom = 0.28f)
    }
}
