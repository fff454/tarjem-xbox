package com.tarjem.xbox.data

import android.content.Context
import com.tarjem.xbox.data.ocr.MlKitOcrEngine
import com.tarjem.xbox.data.ocr.TextChangeDetector
import com.tarjem.xbox.data.settings.AppSettings
import com.tarjem.xbox.data.settings.SettingsRepository
import com.tarjem.xbox.data.translate.GoogleTranslateService
import com.tarjem.xbox.data.xbox.SecureTokenStore
import com.tarjem.xbox.data.xbox.XboxAuthManager
import com.tarjem.xbox.data.xbox.XboxWebRtcManager
import com.tarjem.xbox.data.xbox.XboxXHomeClient
import com.tarjem.xbox.server.LocalTvServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@Serializable
data class TranslatedBlockPayload(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val english: String,
    val arabic: String,
    val textColorHex: String = "#FFFFFF",
    val bgColorHex: String = "#000000"
)

@Serializable
data class LiveTranslationPayload(
    val type: String = "subtitle", // "subtitle" | "quest" | "style" | "clear"
    val english: String = "",
    val arabic: String = "",
    val questEnglish: String = "",
    val questArabic: String = "",
    val blocks: List<TranslatedBlockPayload> = emptyList(),
    val inPlaceReplaceMode: Boolean = true,
    val timestampMs: Long = System.currentTimeMillis(),
    val fontSizeSp: Float = 22f,
    val textColorHex: String = "#FFFFFF",
    val backgroundColorHex: String = "#000000",
    val backgroundOpacity: Float = 0.72f,
    val subtitleBottomPercent: Float = 0.08f,
    val showEnglishOriginal: Boolean = false,
    val showQuestBox: Boolean = false
)

data class HistoryEntry(
    val id: Long,
    val channel: String,
    val english: String,
    val arabic: String,
    val timestampMs: Long
)

class AppContainer(context: Context) {

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    val tokenStore = SecureTokenStore(context)
    val authManager = XboxAuthManager(httpClient, tokenStore)
    val xHomeClient = XboxXHomeClient(httpClient, authManager)
    val webRtcManager = XboxWebRtcManager(context, xHomeClient)
    val ocrEngine = MlKitOcrEngine()
    val changeDetector = TextChangeDetector()
    val translateService = GoogleTranslateService(httpClient)
    val settingsRepository = SettingsRepository(context)
    val localTvServer = LocalTvServer(context)

    private val _livePayload = MutableStateFlow(LiveTranslationPayload())
    val livePayload: StateFlow<LiveTranslationPayload> = _livePayload.asStateFlow()

    private val _isSessionRunning = MutableStateFlow(false)
    val isSessionRunning: StateFlow<Boolean> = _isSessionRunning.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private var nextHistoryId = 1L

    fun updateLivePayload(transform: (LiveTranslationPayload) -> LiveTranslationPayload) {
        _livePayload.value = transform(_livePayload.value)
        localTvServer.broadcast(_livePayload.value)
    }

    fun applyStyle(settings: AppSettings) {
        updateLivePayload {
            it.copy(
                type = "style",
                fontSizeSp = settings.fontSizeSp,
                textColorHex = settings.textColorHex,
                backgroundColorHex = settings.backgroundColorHex,
                backgroundOpacity = settings.backgroundOpacity,
                subtitleBottomPercent = settings.subtitleBottomPercent,
                showEnglishOriginal = settings.showEnglishOriginal,
                showQuestBox = settings.enableQuestBox,
                inPlaceReplaceMode = settings.inPlaceReplaceMode
            )
        }
    }

    fun pushHistory(channel: String, english: String, arabic: String) {
        val entry = HistoryEntry(
            id = nextHistoryId++,
            channel = channel,
            english = english,
            arabic = arabic,
            timestampMs = System.currentTimeMillis()
        )
        _history.value = (listOf(entry) + _history.value).take(200)
    }

    fun clearHistory() {
        _history.value = emptyList()
    }

    fun setSessionState(running: Boolean, paused: Boolean = false) {
        _isSessionRunning.value = running
        _isPaused.value = paused
    }
}
