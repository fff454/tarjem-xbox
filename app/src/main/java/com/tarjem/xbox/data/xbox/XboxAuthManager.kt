package com.tarjem.xbox.data.xbox

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Implements the full Xbox Live → XSTS → GSSV (xHome) authentication cascade:
 *  1. Microsoft Account OAuth2 (WebView Auth Code OR Device Code Flow)
 *  2. Xbox Live User Token: https://user.auth.xboxlive.com/user/authenticate
 *  3. XSTS Token (RelyingParty: http://gssv.xboxlive.com/)
 *  4. GSSV xHome Streaming Token: https://xhome.gssv-play-prod.xboxlive.com/v2/login/user
 */
class XboxAuthManager(
    private val httpClient: OkHttpClient,
    private val tokenStore: SecureTokenStore
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Volatile
    var currentTokens: XboxTokens = tokenStore.load()
        private set

    fun buildAuthorizeUrl(): String = Uri.parse(MSA_AUTHORIZE_URL)
        .buildUpon()
        .appendQueryParameter("client_id", XBOX_LIVE_CLIENT_ID)
        .appendQueryParameter("response_type", "code")
        .appendQueryParameter("approval_prompt", "auto")
        .appendQueryParameter("scope", XBOX_LIVE_SCOPE)
        .appendQueryParameter("redirect_uri", OAUTH_REDIRECT_URI)
        .build()
        .toString()

    fun extractAuthCodeFromRedirect(url: String): String? {
        val uri = Uri.parse(url)
        if (!url.startsWith(OAUTH_REDIRECT_URI)) return null
        return uri.getQueryParameter("code")
    }

    /**
     * Completes full login from an OAuth2 authorization code captured via WebView.
     */
    suspend fun signInWithAuthCode(authCode: String): Result<XboxTokens> = withContext(Dispatchers.IO) {
        runCatching {
            val form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("client_id", XBOX_LIVE_CLIENT_ID)
                .add("code", authCode)
                .add("scope", XBOX_LIVE_SCOPE)
                .add("redirect_uri", OAUTH_REDIRECT_URI)
                .build()

            val (accessToken, refreshToken, expiresIn) = requestMsaToken(MSA_LIVE_TOKEN_URL, form)
            exchangeMsaForXHomeTokens(accessToken, refreshToken, expiresIn, rpsPrefix = "t=")
        }
    }

    /**
     * Starts Microsoft Device Code flow (alternative when user prefers signing in on another device/browser).
     */
    suspend fun startDeviceCodeLogin(): Result<DeviceCodeResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val form = FormBody.Builder()
                .add("client_id", XBOX_DEVICE_CLIENT_ID)
                .add("scope", DEVICE_OAUTH_SCOPE)
                .build()
            val req = Request.Builder()
                .url(MSA_DEVICE_CODE_URL)
                .post(form)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("فشل بدء تسجيل الدخول برمز الجهاز (${resp.code})")
                }
                json.decodeFromString<DeviceCodeResponse>(body)
            }
        }
    }

    /**
     * Polls Microsoft token endpoint until user completes device code approval.
     */
    suspend fun pollDeviceCodeToken(device: DeviceCodeResponse): Result<XboxTokens> =
        withContext(Dispatchers.IO) {
            runCatching {
                val intervalMs = (device.interval.coerceAtLeast(3)) * 1000L
                val deadlineMs = System.currentTimeMillis() + device.expiresIn * 1000L

                while (System.currentTimeMillis() < deadlineMs) {
                    val form = FormBody.Builder()
                        .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                        .add("client_id", XBOX_DEVICE_CLIENT_ID)
                        .add("device_code", device.deviceCode)
                        .build()

                    val req = Request.Builder().url(MSA_TOKEN_URL).post(form).build()
                    val result = httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        val obj = json.parseToJsonElement(body).jsonObject
                        if (resp.isSuccessful) {
                            Triple(
                                obj["access_token"]?.jsonPrimitive?.content.orEmpty(),
                                obj["refresh_token"]?.jsonPrimitive?.content.orEmpty(),
                                obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 3600
                            )
                        } else {
                            val err = obj["error"]?.jsonPrimitive?.content.orEmpty()
                            if (err == "authorization_pending" || err == "slow_down") {
                                null
                            } else {
                                throw IOException("فشل التحقق من تسجيل الدخول: $err")
                            }
                        }
                    }

                    if (result != null) {
                        return@runCatching exchangeMsaForXHomeTokens(
                            result.first,
                            result.second,
                            result.third,
                            rpsPrefix = "d="
                        )
                    }
                    delay(intervalMs)
                }
                throw IOException("انتهت صلاحية رمز الدخول. يرجى المحاولة مرة أخرى.")
            }
        }

    /**
     * Ensures we have a valid, non-expired GSSV `gsToken`, refreshing automatically if needed.
     */
    suspend fun ensureFreshGsToken(): Result<XboxTokens> = withContext(Dispatchers.IO) {
        val tokens = currentTokens
        if (tokens.isGsTokenFresh) return@withContext Result.success(tokens)
        if (tokens.msaRefreshToken.isBlank()) {
            return@withContext Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب Xbox أولاً"))
        }

        runCatching {
            val liveForm = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("client_id", XBOX_LIVE_CLIENT_ID)
                .add("refresh_token", tokens.msaRefreshToken)
                .add("scope", XBOX_LIVE_SCOPE)
                .build()
            val (accessToken, refreshToken, expiresIn) = requestMsaToken(MSA_LIVE_TOKEN_URL, liveForm)
            exchangeMsaForXHomeTokens(
                accessToken,
                refreshToken.ifBlank { tokens.msaRefreshToken },
                expiresIn,
                rpsPrefix = "t="
            )
        }
    }

    fun signOut() {
        currentTokens = XboxTokens()
        tokenStore.clear()
    }

    private fun requestMsaToken(url: String, form: FormBody): Triple<String, String, Int> {
        val req = Request.Builder()
            .url(url)
            .post(form)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("فشل الحصول على رمز Microsoft (${resp.code})")
            }
            val obj = json.parseToJsonElement(body).jsonObject
            val accessToken = obj["access_token"]?.jsonPrimitive?.content
                ?: throw IOException("لم يتم استلام access_token")
            val refreshToken = obj["refresh_token"]?.jsonPrimitive?.content.orEmpty()
            val expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 3600
            return Triple(accessToken, refreshToken, expiresIn)
        }
    }

    private fun exchangeMsaForXHomeTokens(
        msaAccessToken: String,
        msaRefreshToken: String,
        msaExpiresIn: Int,
        rpsPrefix: String = "t="
    ): XboxTokens {
        val nowSec = System.currentTimeMillis() / 1000L

        // Step 2: Xbox Live User Token
        val xblPayload = buildJsonObject {
            put("RelyingParty", "http://auth.xboxlive.com")
            put("TokenType", "JWT")
            putJsonObject("Properties") {
                put("AuthMethod", "RPS")
                put("SiteName", "user.auth.xboxlive.com")
                put("RpsTicket", "$rpsPrefix$msaAccessToken")
            }
        }
        val (userToken, userHash) = postJson(XBL_USER_AUTH_URL, xblPayload).let { obj ->
            val token = obj["Token"]?.jsonPrimitive?.content
                ?: throw IOException("فشل استخراج Xbox userToken")
            val uhs = obj["DisplayClaims"]?.jsonObject
                ?.get("xui")?.jsonArray
                ?.firstOrNull()?.jsonObject
                ?.get("uhs")?.jsonPrimitive?.content.orEmpty()
            token to uhs
        }

        // Step 3a: XSTS for Xbox Live profile (Gamertag display only; non-fatal if skipped)
        var gamertag = currentTokens.gamertag
        runCatching {
            val profileXstsPayload = buildXstsPayload(userToken, "http://xboxlive.com")
            val profileXsts = postJson(XSTS_AUTH_URL, profileXstsPayload)
            gamertag = profileXsts["DisplayClaims"]?.jsonObject
                ?.get("xui")?.jsonArray
                ?.firstOrNull()?.jsonObject
                ?.get("gtg")?.jsonPrimitive?.content.orEmpty()
        }

        // Step 3b: XSTS specifically scoped for Game Streaming Services (GSSV)
        val gssvXstsPayload = buildXstsPayload(userToken, "http://gssv.xboxlive.com/")
        val gssvXstsToken = postJson(XSTS_AUTH_URL, gssvXstsPayload)["Token"]?.jsonPrimitive?.content
            ?: throw IOException("فشل الحصول على رمز XSTS لخدمة اللعب عن بُعد")

        // Step 4: Exchange GSSV XSTS token for xHome Streaming Token (`gsToken`)
        val loginPayload = buildJsonObject {
            put("token", gssvXstsToken)
            put("offeringId", "xhome")
        }
        val gssvReq = Request.Builder()
            .url("${XboxTokens.DEFAULT_XHOME_BASE_URI}/v2/login/user")
            .header("Content-Type", "application/json")
            .header("x-gssv-client", "XboxComBrowser")
            .post(loginPayload.toString().toRequestBody(jsonMedia))
            .build()

        val (gsToken, durationSec, baseUri) = httpClient.newCall(gssvReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("فشل ربط حسابك بخدمة Xbox Remote Play (${resp.code})")
            }
            val obj = json.parseToJsonElement(body).jsonObject
            val token = obj["gsToken"]?.jsonPrimitive?.content
                ?: throw IOException("لم يتم استلام gsToken")
            val duration = obj["durationInSeconds"]?.jsonPrimitive?.intOrNull ?: 14400
            val marketBaseUri = extractDefaultBaseUri(obj["offeringSettings"]?.jsonObject)
                ?: XboxTokens.DEFAULT_XHOME_BASE_URI
            Triple(token, duration, marketBaseUri)
        }

        val tokens = XboxTokens(
            msaAccessToken = msaAccessToken,
            msaRefreshToken = msaRefreshToken,
            msaExpiresAtEpochSec = nowSec + msaExpiresIn,
            userToken = userToken,
            userHash = userHash,
            xstsGssvToken = gssvXstsToken,
            gsToken = gsToken,
            gsTokenExpiresAtEpochSec = nowSec + durationSec,
            baseUri = baseUri.trimEnd('/'),
            gamertag = gamertag
        )
        currentTokens = tokens
        tokenStore.save(tokens)
        return tokens
    }

    private fun buildXstsPayload(userToken: String, relyingParty: String): JsonObject =
        buildJsonObject {
            put("RelyingParty", relyingParty)
            put("TokenType", "JWT")
            putJsonObject("Properties") {
                put("SandboxId", "RETAIL")
                put("UserTokens", buildJsonArray { add(JsonPrimitive(userToken)) })
            }
        }

    private fun extractDefaultBaseUri(offeringSettings: JsonObject?): String? {
        val regions: JsonArray = offeringSettings?.get("regions")?.jsonArray ?: return null
        val defaultRegion = regions.firstOrNull {
            it.jsonObject["isDefault"]?.jsonPrimitive?.content == "true"
        }?.jsonObject ?: regions.firstOrNull()?.jsonObject
        return defaultRegion?.get("baseUri")?.jsonPrimitive?.content
    }

    private fun postJson(url: String, payload: JsonObject): JsonObject {
        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("x-xbl-contract-version", "1")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("خطأ من خادم Xbox ($url): ${resp.code}")
            }
            return json.parseToJsonElement(body).jsonObject
        }
    }

    companion object {
        // Xbox App Live OAuth2 client ID (works directly with login.live.com/oauth20_authorize.srf)
        const val XBOX_LIVE_CLIENT_ID = "000000004c12ae6f"
        const val XBOX_LIVE_SCOPE = "service::user.auth.xboxlive.com::MBI_SSL"

        // Device-code OAuth2 client ID (for login.microsoftonline.com devicecode flow)
        const val XBOX_DEVICE_CLIENT_ID = "1f907974-e22b-4810-a9de-d9647380c97e"
        const val DEVICE_OAUTH_SCOPE = "xboxlive.signin openid profile offline_access"

        const val OAUTH_REDIRECT_URI = "https://login.live.com/oauth20_desktop.srf"

        private const val MSA_AUTHORIZE_URL =
            "https://login.live.com/oauth20_authorize.srf"
        private const val MSA_LIVE_TOKEN_URL =
            "https://login.live.com/oauth20_token.srf"
        private const val MSA_TOKEN_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
        private const val MSA_DEVICE_CODE_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode"
        private const val XBL_USER_AUTH_URL =
            "https://user.auth.xboxlive.com/user/authenticate"
        private const val XSTS_AUTH_URL =
            "https://xsts.auth.xboxlive.com/xsts/authorize"
    }
}
