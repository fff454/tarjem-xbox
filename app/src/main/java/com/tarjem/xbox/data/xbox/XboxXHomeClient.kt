package com.tarjem.xbox.data.xbox

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.TimeZone

/**
 * Direct REST signaling client for Xbox Remote Play (`xHome` GSSV v5/v6 API):
 *  - GET  /v6/servers/home?mr=50
 *  - POST /v5/sessions/home/play
 *  - GET  /v5/sessions/home/{id}/state
 *  - POST/GET /v5/sessions/home/{id}/sdp
 *  - POST/GET /v5/sessions/home/{id}/ice  (strips leading `a=` quirk!)
 *  - POST /v5/sessions/home/{id}/keepalive
 *  - DELETE /v5/sessions/home/{id}
 */
class XboxXHomeClient(
    private val httpClient: OkHttpClient,
    private val authManager: XboxAuthManager
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun buildDeviceInfoHeader(): String = buildJsonObject {
        putJsonObject("appInfo") {
            putJsonObject("env") {
                put("clientAppId", "www.xbox.com")
                put("clientAppType", "browser")
                put("clientAppVersion", "26.1.97")
                put("clientSdkVersion", "8.5.3")
                put("httpEnvironment", "prod")
                put("sdkInstallId", "")
            }
        }
        put("dev", buildJsonObject {
            putJsonObject("hw") {
                put("make", Build.MANUFACTURER)
                put("model", Build.MODEL)
                put("sdktype", "native")
            }
            putJsonObject("os") {
                put("name", "android")
                put("ver", Build.VERSION.RELEASE)
                put("platform", "mobile")
            }
            putJsonObject("displayInfo") {
                putJsonObject("dimensions") {
                    put("widthInPixels", 1920)
                    put("heightInPixels", 1080)
                }
                put("pixelDensity", JsonArray(emptyList()))
            }
        })
    }.toString()

    suspend fun listConsoles(): Result<List<XboxConsole>> = withContext(Dispatchers.IO) {
        val tokens = authManager.ensureFreshGsToken().getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val req = Request.Builder()
                .url("${tokens.baseUri}/v6/servers/home?mr=50")
                .header("Authorization", "Bearer ${tokens.gsToken}")
                .header("Accept", "application/json")
                .header("x-gssv-client", "XboxComBrowser")
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("فشل جلب قائمة أجهزة Xbox (${resp.code})")
                }
                val parsed = json.decodeFromString<ServersHomeResponse>(body)
                parsed.results.map {
                    XboxConsole(
                        serverId = it.serverId,
                        deviceName = it.deviceName,
                        consoleType = it.consoleType,
                        powerState = it.powerState,
                        outOfHomeWarning = it.outOfHomeWarning,
                        wirelessWarning = it.wirelessWarning
                    )
                }
            }
        }
    }

    suspend fun startSession(serverId: String): Result<XHomeSessionResponse> =
        withContext(Dispatchers.IO) {
            val tokens = authManager.ensureFreshGsToken().getOrElse { return@withContext Result.failure(it) }
            runCatching {
                val tzOffsetMin = -(TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000)
                val payload = buildJsonObject {
                    put("clientSessionId", "")
                    put("titleId", "")
                    put("systemUpdateGroup", "")
                    putJsonObject("settings") {
                        put("nanoVersion", "V3;WebrtcTransport.dll")
                        put("enableTextToSpeech", false)
                        put("highContrast", 0)
                        put("locale", "en-US")
                        put("useIceConnection", false)
                        put("timezoneOffsetMinutes", tzOffsetMin)
                        put("sdkType", "web")
                        put("osName", "windows")
                    }
                    put("serverId", serverId)
                    put("fallbackRegionNames", buildJsonArray {})
                }

                val req = Request.Builder()
                    .url("${tokens.baseUri}/v5/sessions/home/play")
                    .header("Authorization", "Bearer ${tokens.gsToken}")
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("X-MS-Device-Info", buildDeviceInfoHeader())
                    .post(payload.toString().toRequestBody(jsonMedia))
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IOException("تعذّر بدء جلسة اللعب عن بُعد (${resp.code}). تأكد أن جهاز Xbox متصل بالإنترنت ومفعّل به Remote Features.")
                    }
                    json.decodeFromString<XHomeSessionResponse>(body)
                }
            }
        }

    suspend fun waitUntilReadyToConnect(
        sessionId: String,
        timeoutMs: Long = 45_000L
    ): Result<XHomeSessionState> = withContext(Dispatchers.IO) {
        val tokens = authManager.ensureFreshGsToken().getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val req = Request.Builder()
                    .url("${tokens.baseUri}/v5/sessions/home/$sessionId/state")
                    .header("Authorization", "Bearer ${tokens.gsToken}")
                    .get()
                    .build()

                val state = httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IOException("فشل فحص حالة الجلسة (${resp.code})")
                    }
                    json.decodeFromString<XHomeSessionState>(body)
                }

                when (state.state) {
                    "ReadyToConnect", "Connected", "Provisioned" -> return@runCatching state
                    "Failed" -> {
                        val reason = state.errorDetails?.message ?: state.errorDetails?.code ?: "غير معروف"
                        throw IOException("رفض جهاز Xbox الاتصال: $reason")
                    }
                }
                delay(1_200L)
            }
            throw IOException("انتهت مهلة انتظار استجابة جهاز Xbox.")
        }
    }

    suspend fun sendSdpOffer(sessionId: String, sdpOffer: String): Result<String> =
        withContext(Dispatchers.IO) {
            val tokens = authManager.ensureFreshGsToken().getOrElse { return@withContext Result.failure(it) }
            runCatching {
                val payload = buildJsonObject {
                    put("messageType", "offer")
                    put("sdp", sdpOffer)
                    putJsonObject("configuration") {
                        put("chatConfiguration", buildJsonObject {
                            put("bytesPerSample", 2)
                            put("expectedClipDurationMs", 20)
                            put("format", buildJsonObject {
                                put("codec", "opus")
                                put("container", "webm")
                            })
                            put("numChannels", 1)
                            put("sampleFrequencyHz", 24000)
                        })
                        put("chat", buildJsonObject {
                            put("minVersion", 1)
                            put("maxVersion", 1)
                        })
                        put("control", buildJsonObject {
                            put("minVersion", 1)
                            put("maxVersion", 3)
                        })
                        put("input", buildJsonObject {
                            put("minVersion", 1)
                            put("maxVersion", 8)
                        })
                        put("message", buildJsonObject {
                            put("minVersion", 1)
                            put("maxVersion", 1)
                        })
                    }
                }

                val postReq = Request.Builder()
                    .url("${tokens.baseUri}/v5/sessions/home/$sessionId/sdp")
                    .header("Authorization", "Bearer ${tokens.gsToken}")
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(jsonMedia))
                    .build()
                httpClient.newCall(postReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("فشل إرسال عرض SDP (${resp.code})")
                    }
                }

                // Poll GET /sdp for remote SDP answer
                val deadline = System.currentTimeMillis() + 20_000L
                while (System.currentTimeMillis() < deadline) {
                    val getReq = Request.Builder()
                        .url("${tokens.baseUri}/v5/sessions/home/$sessionId/sdp")
                        .header("Authorization", "Bearer ${tokens.gsToken}")
                        .get()
                        .build()
                    httpClient.newCall(getReq).execute().use { resp ->
                        if (resp.code == 200) {
                            val raw = resp.body?.string().orEmpty()
                            if (raw.isNotBlank()) {
                                val envelope = json.decodeFromString<ExchangeEnvelope>(raw)
                                val inner = envelope.exchangeResponse
                                if (!inner.isNullOrBlank()) {
                                    val obj = json.parseToJsonElement(inner).jsonObject
                                    val answerSdp = obj["sdp"]?.jsonPrimitive?.content
                                    if (!answerSdp.isNullOrBlank()) return@runCatching answerSdp
                                }
                            }
                        }
                    }
                    delay(800L)
                }
                throw IOException("لم يتم استلام إجابة SDP من جهاز Xbox.")
            }
        }

    suspend fun exchangeIceCandidates(
        sessionId: String,
        localCandidates: List<RemoteIceCandidatePayload>
    ): Result<List<RemoteIceCandidatePayload>> = withContext(Dispatchers.IO) {
        val tokens = authManager.ensureFreshGsToken().getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val serialized = buildJsonArray {
                localCandidates.forEach { c ->
                    add(buildJsonObject {
                        put("candidate", c.candidate)
                        put("sdpMid", c.sdpMid)
                        put("sdpMLineIndex", c.sdpMLineIndex)
                    })
                }
            }.toString()

            val postReq = Request.Builder()
                .url("${tokens.baseUri}/v5/sessions/home/$sessionId/ice")
                .header("Authorization", "Bearer ${tokens.gsToken}")
                .header("Content-Type", "application/json")
                .post(buildJsonObject { put("candidate", serialized) }.toString().toRequestBody(jsonMedia))
                .build()
            httpClient.newCall(postReq).execute().use { /* Accepted asynchronously */ }

            // Poll GET /ice for remote candidates
            val deadline = System.currentTimeMillis() + 15_000L
            while (System.currentTimeMillis() < deadline) {
                val getReq = Request.Builder()
                    .url("${tokens.baseUri}/v5/sessions/home/$sessionId/ice")
                    .header("Authorization", "Bearer ${tokens.gsToken}")
                    .get()
                    .build()

                httpClient.newCall(getReq).execute().use { resp ->
                    if (resp.code == 200) {
                        val raw = resp.body?.string().orEmpty()
                        if (raw.isNotBlank()) {
                            val envelope = json.decodeFromString<ExchangeEnvelope>(raw)
                            val inner = envelope.exchangeResponse
                            if (!inner.isNullOrBlank()) {
                                val arr = json.parseToJsonElement(inner).jsonArray
                                val parsed = arr.mapNotNull { el ->
                                    val obj = el.jsonObject
                                    val rawCand = obj["candidate"]?.jsonPrimitive?.content ?: return@mapNotNull null
                                    // Important Xbox xHome quirk: strip leading "a=" before feeding WebRTC
                                    val cleanCand = rawCand.removePrefix("a=").trim()
                                    if (cleanCand.isBlank() || cleanCand == "end-of-candidates") return@mapNotNull null
                                    RemoteIceCandidatePayload(
                                        candidate = cleanCand,
                                        sdpMid = obj["sdpMid"]?.jsonPrimitive?.content,
                                        sdpMLineIndex = obj["sdpMLineIndex"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                                    )
                                }
                                if (parsed.isNotEmpty()) return@runCatching parsed
                            }
                        }
                    }
                }
                delay(800L)
            }
            emptyList()
        }
    }

    suspend fun sendKeepAlive(sessionId: String) = withContext(Dispatchers.IO) {
        val tokens = authManager.currentTokens
        if (tokens.gsToken.isBlank()) return@withContext
        runCatching {
            val req = Request.Builder()
                .url("${tokens.baseUri}/v5/sessions/home/$sessionId/keepalive")
                .header("Authorization", "Bearer ${tokens.gsToken}")
                .post("".toRequestBody(jsonMedia))
                .build()
            httpClient.newCall(req).execute().close()
        }
    }

    suspend fun stopSession(sessionId: String) = withContext(Dispatchers.IO) {
        val tokens = authManager.currentTokens
        if (tokens.gsToken.isBlank()) return@withContext
        runCatching {
            val req = Request.Builder()
                .url("${tokens.baseUri}/v5/sessions/home/$sessionId")
                .header("Authorization", "Bearer ${tokens.gsToken}")
                .delete()
                .build()
            httpClient.newCall(req).execute().close()
        }
    }
}
