package com.tarjem.xbox.ui

import android.app.Application
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tarjem.xbox.TarjemApplication
import com.tarjem.xbox.data.HistoryEntry
import com.tarjem.xbox.data.LiveTranslationPayload
import com.tarjem.xbox.data.ocr.CaptureRegion
import com.tarjem.xbox.data.settings.AppSettings
import com.tarjem.xbox.data.xbox.DeviceCodeResponse
import com.tarjem.xbox.data.xbox.StreamConnectionState
import com.tarjem.xbox.data.xbox.XboxConsole
import com.tarjem.xbox.data.xbox.XboxTokens
import com.tarjem.xbox.service.TranslationSessionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TarjemApplication
    private val container = app.container

    val settings: StateFlow<AppSettings> = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val streamState: StateFlow<StreamConnectionState> = container.webRtcManager.connectionState
    val livePayload: StateFlow<LiveTranslationPayload> = container.livePayload
    val isSessionRunning: StateFlow<Boolean> = container.isSessionRunning
    val isPaused: StateFlow<Boolean> = container.isPaused
    val history: StateFlow<List<HistoryEntry>> = container.history
    val tvServerRunning: StateFlow<Boolean> = container.localTvServer.isRunning
    val tvClientsCount: StateFlow<Int> = container.localTvServer.connectedClients

    val eglContext get() = container.webRtcManager.eglBase.eglBaseContext

    private val _tokens = MutableStateFlow(container.authManager.currentTokens)
    val tokens: StateFlow<XboxTokens> = _tokens.asStateFlow()

    private val _consoles = MutableStateFlow<List<XboxConsole>>(emptyList())
    val consoles: StateFlow<List<XboxConsole>> = _consoles.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _deviceCode = MutableStateFlow<DeviceCodeResponse?>(null)
    val deviceCode: StateFlow<DeviceCodeResponse?> = _deviceCode.asStateFlow()

    init {
        if (_tokens.value.isSignedIn) {
            refreshConsoles()
        }
    }

    fun getAuthorizeUrl(): String = container.authManager.buildAuthorizeUrl()

    fun extractAuthCode(url: String): String? = container.authManager.extractAuthCodeFromRedirect(url)

    fun getTvUrl(): String = container.localTvServer.getDisplayUrl(settings.value.tvServerPort)

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(app)

    fun attachPreviewRenderer(renderer: org.webrtc.SurfaceViewRenderer?) {
        container.webRtcManager.attachPreviewRenderer(renderer)
    }

    fun completeWebViewLogin(authCode: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _statusMessage.value = "جارٍ ربط حساب Xbox الخاص بك…"
            container.authManager.signInWithAuthCode(authCode)
                .onSuccess { tokens ->
                    _tokens.value = tokens
                    _statusMessage.value = "تم تسجيل الدخول بنجاح!"
                    refreshConsoles()
                    onSuccess()
                }
                .onFailure { err ->
                    _statusMessage.value = err.message ?: "فشل تسجيل الدخول"
                }
            _isBusy.value = false
        }
    }

    fun startDeviceCodeLogin(onSuccess: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _statusMessage.value = "جارٍ توليد رمز الدخول…"
            container.authManager.startDeviceCodeLogin()
                .onSuccess { code ->
                    _deviceCode.value = code
                    _statusMessage.value = "أدخل الرمز في صفحة Microsoft لإكمال الربط"
                    _isBusy.value = false
                    container.authManager.pollDeviceCodeToken(code)
                        .onSuccess { tokens ->
                            _deviceCode.value = null
                            _tokens.value = tokens
                            _statusMessage.value = "تم تسجيل الدخول بنجاح!"
                            refreshConsoles()
                            onSuccess()
                        }
                        .onFailure { err ->
                            _deviceCode.value = null
                            _statusMessage.value = err.message
                        }
                }
                .onFailure { err ->
                    _statusMessage.value = err.message
                    _isBusy.value = false
                }
        }
    }

    fun signOut() {
        TranslationSessionService.stop(app)
        container.authManager.signOut()
        _tokens.value = XboxTokens()
        _consoles.value = emptyList()
        _statusMessage.value = "تم تسجيل الخروج"
    }

    fun refreshConsoles() {
        viewModelScope.launch {
            _isBusy.value = true
            container.xHomeClient.listConsoles()
                .onSuccess { list ->
                    _consoles.value = list
                    if (list.isEmpty()) {
                        _statusMessage.value = "لم يتم العثور على أجهزة Xbox مرتبطة بحسابك"
                    }
                }
                .onFailure { err ->
                    _statusMessage.value = err.message ?: "فشل جلب أجهزة Xbox"
                }
            _isBusy.value = false
        }
    }

    fun startTranslation(console: XboxConsole) {
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(lastConsoleServerId = console.serverId) }
        }
        TranslationSessionService.startForConsole(app, console)
        _statusMessage.value = "تم بدء جلسة الترجمة على ${console.deviceName}"
    }

    fun startTvServerPreview() {
        val intent = Intent(app, TranslationSessionService::class.java).apply {
            action = TranslationSessionService.ACTION_START_TV_ONLY
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent)
        } else {
            app.startService(intent)
        }
        _statusMessage.value = "تم تشغيل شاشة التلفزيون على ${getTvUrl()}"
    }

    fun togglePause() {
        app.startService(Intent(app, TranslationSessionService::class.java).apply {
            action = TranslationSessionService.ACTION_TOGGLE_PAUSE
        })
    }

    fun stopSession() {
        TranslationSessionService.stop(app)
    }

    fun sendTestTranslation() {
        viewModelScope.launch {
            val sampleEn = "Hold on, we need to reach the tower before sunset."
            val s = settings.value
            val translated = container.translateService.translateEnToAr(
                text = sampleEn,
                mode = s.translateMode,
                cloudApiKey = s.cloudApiKey
            ).getOrElse { "تمهل، علينا الوصول إلى البرج قبل غروب الشمس." }

            container.localTvServer.start(s.tvServerPort)
            container.updateLivePayload {
                it.copy(
                    type = "subtitle",
                    english = sampleEn,
                    arabic = translated,
                    questEnglish = "Objective: Reach the Watchtower",
                    questArabic = "المهمة: الوصول إلى برج المراقبة",
                    timestampMs = System.currentTimeMillis()
                )
            }
            container.pushHistory("تجربة", sampleEn, translated)
            _statusMessage.value = "تم إرسال ترجمة تجريبية عبر مترجم قوقل!"
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            container.settingsRepository.update(transform)
        }
    }

    fun updateSubtitleRegion(region: CaptureRegion) {
        updateSettings { it.copy(subtitleRegion = region.clamped()) }
    }

    fun updateQuestRegion(region: CaptureRegion) {
        updateSettings { it.copy(questRegion = region.clamped()) }
    }

    fun clearHistory() {
        container.clearHistory()
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }
}
