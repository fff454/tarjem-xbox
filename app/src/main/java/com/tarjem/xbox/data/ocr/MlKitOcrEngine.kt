package com.tarjem.xbox.data.ocr

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.sqrt

/**
 * Raw OCR block detected inside the full game frame, with normalized coordinates (0f..1f)
 * and automatically sampled foreground text color + background color for seamless in-place replacement.
 */
data class DetectedOcrBlock(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val text: String,
    val textColorHex: String,
    val bgColorHex: String
)

/**
 * On-device English OCR powered by Google ML Kit Text Recognition.
 * Extracts individual text blocks with bounding boxes and samples original text/background colors
 * so Arabic translations can replace the English text right in place (like Google Translate Lens).
 */
class MlKitOcrEngine {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognizeRegionBlocks(fullFrame: Bitmap, region: CaptureRegion): List<DetectedOcrBlock> {
        val safe = region.clamped()
        val cropX = (safe.left * fullFrame.width).toInt().coerceIn(0, fullFrame.width - 1)
        val cropY = (safe.top * fullFrame.height).toInt().coerceIn(0, fullFrame.height - 1)
        val cropW = ((safe.right - safe.left) * fullFrame.width).toInt().coerceIn(1, fullFrame.width - cropX)
        val cropH = ((safe.bottom - safe.top) * fullFrame.height).toInt().coerceIn(1, fullFrame.height - cropY)

        val cropped = Bitmap.createBitmap(fullFrame, cropX, cropY, cropW, cropH)
        return try {
            val image = InputImage.fromBitmap(cropped, 0)
            val result = recognizer.process(image).await()
            val fw = fullFrame.width.toFloat()
            val fh = fullFrame.height.toFloat()

            result.textBlocks.mapNotNull { block ->
                val cleaned = cleanGameSubtitleText(block.text)
                if (!isMeaningfulEnglishText(cleaned)) return@mapNotNull null
                val box = block.boundingBox ?: return@mapNotNull null

                val (fgHex, bgHex) = sampleBlockColors(cropped, box)

                DetectedOcrBlock(
                    left = ((cropX + box.left) / fw).coerceIn(0f, 0.98f),
                    top = ((cropY + box.top) / fh).coerceIn(0f, 0.98f),
                    right = ((cropX + box.right) / fw).coerceIn(0.02f, 1f),
                    bottom = ((cropY + box.bottom) / fh).coerceIn(0.02f, 1f),
                    text = cleaned,
                    textColorHex = fgHex,
                    bgColorHex = bgHex
                )
            }
        } finally {
            if (cropped !== fullFrame) {
                cropped.recycle()
            }
        }
    }

    suspend fun recognizeRegion(fullFrame: Bitmap, region: CaptureRegion): String {
        val blocks = recognizeRegionBlocks(fullFrame, region)
        return blocks.joinToString(" ") { it.text }.trim()
    }

    /**
     * Filters out pure HUD numbers (like "073", "KM/H") and tiny 1-2 char button glyphs.
     */
    private fun isMeaningfulEnglishText(text: String): Boolean {
        if (text.length < 3) return false
        val letterCount = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        val digitCount = text.count { it.isDigit() }
        if (letterCount < 3) return false
        if (digitCount > letterCount) return false
        val lower = text.lowercase()
        if (lower in setOf("kmh", "mph", "rpm", "fps", "na link o", "link")) return false
        return true
    }

    /**
     * Samples the average border background color and the highest-contrast interior text color.
     */
    private fun sampleBlockColors(bitmap: Bitmap, box: Rect): Pair<String, String> {
        val w = bitmap.width
        val h = bitmap.height
        val l = box.left.coerceIn(0, w - 1)
        val t = box.top.coerceIn(0, h - 1)
        val r = box.right.coerceIn(l + 1, w)
        val b = box.bottom.coerceIn(t + 1, h)

        // 1) Background color from border ring around the bounding box
        var bgR = 0L; var bgG = 0L; var bgB = 0L; var bgCount = 0
        val sampleStepX = ((r - l) / 14).coerceAtLeast(1)
        val sampleStepY = ((b - t) / 8).coerceAtLeast(1)

        val topEdge = (t - 2).coerceIn(0, h - 1)
        val botEdge = (b + 1).coerceIn(0, h - 1)
        var x = l
        while (x < r) {
            val c1 = bitmap.getPixel(x, topEdge)
            val c2 = bitmap.getPixel(x, botEdge)
            bgR += Color.red(c1) + Color.red(c2)
            bgG += Color.green(c1) + Color.green(c2)
            bgB += Color.blue(c1) + Color.blue(c2)
            bgCount += 2
            x += sampleStepX
        }
        val leftEdge = (l - 2).coerceIn(0, w - 1)
        val rightEdge = (r + 1).coerceIn(0, w - 1)
        var y = t
        while (y < b) {
            val c1 = bitmap.getPixel(leftEdge, y)
            val c2 = bitmap.getPixel(rightEdge, y)
            bgR += Color.red(c1) + Color.red(c2)
            bgG += Color.green(c1) + Color.green(c2)
            bgB += Color.blue(c1) + Color.blue(c2)
            bgCount += 2
            y += sampleStepY
        }

        val avgBgR = if (bgCount > 0) (bgR / bgCount).toInt() else 12
        val avgBgG = if (bgCount > 0) (bgG / bgCount).toInt() else 12
        val avgBgB = if (bgCount > 0) (bgB / bgCount).toInt() else 12

        // 2) Foreground text color from top-contrast pixels inside the box
        val candidates = ArrayList<Pair<Double, Int>>(120)
        y = t
        while (y < b) {
            x = l
            while (x < r) {
                val c = bitmap.getPixel(x, y)
                val dr = Color.red(c) - avgBgR
                val dg = Color.green(c) - avgBgG
                val db = Color.blue(c) - avgBgB
                val dist = sqrt((dr * dr + dg * dg + db * db).toDouble())
                candidates.add(dist to c)
                x += sampleStepX
            }
            y += sampleStepY
        }

        val fgHex = if (candidates.isNotEmpty()) {
            candidates.sortByDescending { it.first }
            val take = (candidates.size / 5).coerceIn(1, 24)
            var fgR = 0L; var fgG = 0L; var fgB = 0L
            for (i in 0 until take) {
                val c = candidates[i].second
                fgR += Color.red(c)
                fgG += Color.green(c)
                fgB += Color.blue(c)
            }
            toHex((fgR / take).toInt(), (fgG / take).toInt(), (fgB / take).toInt())
        } else {
            val lum = (0.299 * avgBgR + 0.587 * avgBgG + 0.114 * avgBgB)
            if (lum > 140) "#111111" else "#FFFFFF"
        }

        return fgHex to toHex(avgBgR, avgBgG, avgBgB)
    }

    private fun toHex(r: Int, g: Int, b: Int): String =
        String.format("#%02X%02X%02X", r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

    fun cleanGameSubtitleText(raw: String): String {
        val lines = raw.lines()
            .map { it.trim() }
            .filter { line -> line.length >= 2 && line.any { it.isLetter() } }
        if (lines.isEmpty()) return ""
        return lines.joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("^[^A-Za-z0-9\"'\\[]+"), "")
            .trim()
    }

    fun close() {
        recognizer.close()
    }
}
