package com.tarjem.xbox.data.translate

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.LinkedHashMap

enum class TranslationEngineMode {
    /** Free Google Translate endpoint (no API key required) */
    FREE_GOOGLE,

    /** Official Google Cloud Translation API v2 (uses user's own API key) */
    GOOGLE_CLOUD_API
}

/**
 * Dual-mode Google Translate client (English → Arabic):
 *  - Mode 1 (default): Free Google Translate (`translate.googleapis.com/translate_a/single?client=gtx`)
 *  - Mode 2 (optional): Official Google Cloud Translation API v2 (when an API key is configured)
 * Includes an in-memory LRU cache (500 entries) so repeated menu/dialogue lines translate instantaneously.
 */
class GoogleTranslateService(
    private val httpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val cache: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > MAX_CACHE_SIZE
        }
    )

    suspend fun translateEnToAr(
        text: String,
        mode: TranslationEngineMode = TranslationEngineMode.FREE_GOOGLE,
        cloudApiKey: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return@withContext Result.success("")

        val cacheKey = "${mode.name}:$cleaned"
        cache[cacheKey]?.let { return@withContext Result.success(it) }

        runCatching {
            val translated = if (mode == TranslationEngineMode.GOOGLE_CLOUD_API && cloudApiKey.isNotBlank()) {
                translateViaCloudApiV2(cleaned, cloudApiKey.trim())
            } else {
                translateViaFreeGoogleEndpoint(cleaned)
            }
            if (translated.isNotBlank()) {
                cache[cacheKey] = translated
            }
            translated
        }
    }

    private fun translateViaFreeGoogleEndpoint(text: String): String {
        val encoded = URLEncoder.encode(text, StandardCharsets.UTF_8.name())
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=ar&dt=t&q=$encoded"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("خطأ من مترجم قوقل (${resp.code})")
            }
            val root = json.parseToJsonElement(body).jsonArray
            val sentences = root.firstOrNull()?.jsonArray ?: return ""
            return buildString {
                for (item in sentences) {
                    val part = item.jsonArray.firstOrNull()?.jsonPrimitive?.content.orEmpty()
                    append(part)
                }
            }.trim()
        }
    }

    private fun translateViaCloudApiV2(text: String, apiKey: String): String {
        val url = "https://translation.googleapis.com/language/translate/v2?key=$apiKey"
        val payload = buildJsonObject {
            put("q", text)
            put("source", "en")
            put("target", "ar")
            put("format", "text")
        }
        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("خطأ من Google Cloud Translate (${resp.code}) — تحقق من مفتاح API")
            }
            val root = json.parseToJsonElement(body).jsonObject
            return root["data"]?.jsonObject
                ?.get("translations")?.jsonArray
                ?.firstOrNull()?.jsonObject
                ?.get("translatedText")?.jsonPrimitive?.content
                ?.trim()
                .orEmpty()
        }
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        private const val MAX_CACHE_SIZE = 500
    }
}
