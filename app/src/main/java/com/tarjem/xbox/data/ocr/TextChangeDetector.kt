package com.tarjem.xbox.data.ocr

import kotlin.math.abs
import kotlin.math.max

/**
 * Filters duplicate or near-identical OCR frames caused by minor compression artifacts,
 * keeping Google Translate calls fast, clean, and rate-limit safe.
 */
class TextChangeDetector(
    private val similarityThreshold: Double = 0.86
) {
    private var lastSubtitleText: String = ""
    private var lastQuestText: String = ""

    fun shouldTranslateSubtitle(rawText: String): Boolean {
        val cleaned = normalize(rawText)
        if (cleaned.length < 2) {
            return false
        }
        if (isTooSimilar(cleaned, lastSubtitleText)) {
            return false
        }
        lastSubtitleText = cleaned
        return true
    }

    fun shouldTranslateQuest(rawText: String): Boolean {
        val cleaned = normalize(rawText)
        if (cleaned.length < 2) {
            return false
        }
        if (isTooSimilar(cleaned, lastQuestText)) {
            return false
        }
        lastQuestText = cleaned
        return true
    }

    fun reset() {
        lastSubtitleText = ""
        lastQuestText = ""
    }

    private fun isTooSimilar(a: String, b: String): Boolean {
        if (b.isEmpty()) return false
        if (a == b) return true
        val maxLen = max(a.length, b.length)
        if (abs(a.length - b.length).toDouble() / maxLen > 0.35) return false
        val dist = levenshteinDistance(a, b)
        val similarity = 1.0 - (dist.toDouble() / maxLen)
        return similarity >= similarityThreshold
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    internal fun levenshteinDistance(s1: String, s2: String): Int {
        val m = s1.length
        val n = s2.length
        val prev = IntArray(n + 1) { it }
        val curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            for (j in 1..n) {
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, n + 1)
        }
        return prev[n]
    }
}
