package com.tarjem.xbox.data.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

/**
 * On-device English OCR powered by Google ML Kit Text Recognition.
 * Zero video frames leave the phone — only extracted English text is sent to Google Translate.
 */
class MlKitOcrEngine {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognizeRegion(fullFrame: Bitmap, region: CaptureRegion): String {
        val safe = region.clamped()
        val x = (safe.left * fullFrame.width).toInt().coerceIn(0, fullFrame.width - 1)
        val y = (safe.top * fullFrame.height).toInt().coerceIn(0, fullFrame.height - 1)
        val w = ((safe.right - safe.left) * fullFrame.width).toInt().coerceIn(1, fullFrame.width - x)
        val h = ((safe.bottom - safe.top) * fullFrame.height).toInt().coerceIn(1, fullFrame.height - y)

        val cropped = Bitmap.createBitmap(fullFrame, x, y, w, h)
        return try {
            val image = InputImage.fromBitmap(cropped, 0)
            val result = recognizer.process(image).await()
            cleanGameSubtitleText(result.text)
        } finally {
            if (cropped !== fullFrame) {
                cropped.recycle()
            }
        }
    }

    /**
     * Cleans common OCR artifacts from game subtitles (stray line breaks, isolated button glyph letters).
     */
    fun cleanGameSubtitleText(raw: String): String {
        val lines = raw.lines()
            .map { it.trim() }
            .filter { line ->
                // Ignore empty lines or single stray symbols
                line.length >= 2 && line.any { it.isLetter() }
            }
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
