package com.tarjem.xbox.data.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextChangeDetectorTest {

    @Test
    fun filtersNearDuplicateSubtitles() {
        val detector = TextChangeDetector(similarityThreshold = 0.85)
        assertTrue(detector.shouldTranslateSubtitle("Hello traveler, welcome to the village."))
        assertFalse(detector.shouldTranslateSubtitle("Hello traveler, welcome to the village!"))
        assertFalse(detector.shouldTranslateSubtitle("Hello traveler welcome to the vilage."))
        assertTrue(detector.shouldTranslateSubtitle("Follow me to the north gate quickly."))
    }

    @Test
    fun ignoresVeryShortNoise() {
        val detector = TextChangeDetector()
        assertFalse(detector.shouldTranslateSubtitle(""))
        assertFalse(detector.shouldTranslateSubtitle("A"))
        assertFalse(detector.shouldTranslateSubtitle(".."))
    }

    @Test
    fun clampsCaptureRegionBounds() {
        val region = CaptureRegion(left = -0.5f, top = 0.99f, right = 1.5f, bottom = 0.1f).clamped()
        assertEquals(0f, region.left, 0.001f)
        assertTrue(region.right <= 1f)
        assertTrue(region.right > region.left)
        assertTrue(region.bottom > region.top)
        assertTrue(region.bottom <= 1f)
    }
}
