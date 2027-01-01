package com.tarjem.xbox.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.tarjem.xbox.MainActivity
import com.tarjem.xbox.R
import com.tarjem.xbox.TarjemApplication
import com.tarjem.xbox.data.TranslatedBlockPayload
import com.tarjem.xbox.data.settings.AppSettings
import com.tarjem.xbox.data.xbox.XboxConsole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground Service orchestrating:
 *  - WakeLock & WifiLock so Android doesn't throttle or disconnect Xbox Remote Play.
 *  - Block-by-block OCR + original text/background color sampling.
 *  - Google Translate (EN → AR) with cache.
 *  - Simultaneous Floating Overlay + In-place Stream Preview + Local TV WebSocket Server.
 */
class TranslationSessionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var overlayController: FloatingOverlayController
    private val isProcessingFrame = AtomicBoolean(false)

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var latestSettings = AppSettings()

    override fun onCreate() {
        super.onCreate()
        overlayController = FloatingOverlayController(this)
        val container = (application as TarjemApplication).container

        serviceScope.launch {
            container.settingsRepository.settingsFlow.collectLatest { settings ->
                latestSettings = settings
                container.webRtcManager.captureIntervalMs = settings.captureIntervalMs.toLong()
                container.applyStyle(settings)
                withContext(Dispatchers.Main) {
                    if (settings.enableOverlayAboveScreen && container.isSessionRunning.value) {
                        overlayController.show(settings)
                    } else if (!settings.enableOverlayAboveScreen) {
                        overlayController.hide()
                    }
                }
            }
        }

        serviceScope.launch {
            container.livePayload.collectLatest { payload ->
                withContext(Dispatchers.Main) {
                    overlayController.update(payload)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as TarjemApplication).container
        when (intent?.action) {
            ACTION_STOP -> {
                stopSession()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                val nextPaused = !container.isPaused.value
                container.setSessionState(running = true, paused = nextPaused)
                updateNotification(paused = nextPaused)
                return START_STICKY
            }
            ACTION_START -> {
                val serverId = intent.getStringExtra(EXTRA_SERVER_ID).orEmpty()
                val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME).orEmpty().ifBlank { "Xbox" }
                val consoleType = intent.getStringExtra(EXTRA_CONSOLE_TYPE).orEmpty().ifBlank { "Xbox" }
                startForeground(NOTIF_ID, buildNotification(paused = false))
                acquireLocks()
                startSession(XboxConsole(serverId = serverId, deviceName = deviceName, consoleType = consoleType))
            }
            ACTION_START_TV_ONLY -> {
                startForeground(NOTIF_ID, buildNotification(paused = false))
                container.localTvServer.start(latestSettings.tvServerPort)
                if (latestSettings.enableOverlayAboveScreen) {
                    overlayController.show(latestSettings)
                }
            }
        }
        return START_STICKY
    }

    private fun acquireLocks() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TarjemXbox::StreamWakeLock")
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(4 * 60 * 60 * 1000L) // up to 4 hours
            }
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (wifiLock == null) {
                @Suppress("DEPRECATION")
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "TarjemXbox::WifiLock")
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    }

    private fun startSession(console: XboxConsole) {
        val container = (application as TarjemApplication).container
        container.changeDetector.reset()
        container.setSessionState(running = true, paused = false)
        container.localTvServer.start(latestSettings.tvServerPort)

        if (latestSettings.enableOverlayAboveScreen) {
            overlayController.show(latestSettings)
        }

        container.webRtcManager.onFrameBitmap = { bitmap ->
            if (!container.isPaused.value) {
                processFrameAsync(bitmap)
            } else {
                bitmap.recycle()
            }
        }

        serviceScope.launch {
            if (console.serverId.isNotBlank()) {
                container.webRtcManager.connectToConsole(console)
            }
        }
    }

    private fun processFrameAsync(frame: Bitmap) {
        if (!isProcessingFrame.compareAndSet(false, true)) {
            frame.recycle()
            return
        }
        val container = (application as TarjemApplication).container
        val settings = latestSettings

        serviceScope.launch {
            try {
                // 1) Block-by-block OCR + automatic color sampling
                val subBlocks = container.ocrEngine.recognizeRegionBlocks(frame, settings.subtitleRegion)
                val joinedEnglish = subBlocks.joinToString(" ") { it.text }.trim()

                if (container.changeDetector.shouldTranslateSubtitle(joinedEnglish)) {
                    val translatedBlocks = ArrayList<TranslatedBlockPayload>(subBlocks.size)
                    for (blk in subBlocks) {
                        val ar = container.translateService.translateEnToAr(
                            text = blk.text,
                            mode = settings.translateMode,
                            cloudApiKey = settings.cloudApiKey
                        ).getOrNull().orEmpty()
                        if (ar.isNotBlank()) {
                            translatedBlocks.add(
                                TranslatedBlockPayload(
                                    left = blk.left,
                                    top = blk.top,
                                    right = blk.right,
                                    bottom = blk.bottom,
                                    english = blk.text,
                                    arabic = ar,
                                    textColorHex = blk.textColorHex,
                                    bgColorHex = blk.bgColorHex
                                )
                            )
                        }
                    }

                    if (translatedBlocks.isNotEmpty()) {
                        val joinedArabic = translatedBlocks.joinToString(" ") { it.arabic }
                        container.updateLivePayload {
                            it.copy(
                                type = "subtitle",
                                english = joinedEnglish,
                                arabic = joinedArabic,
                                blocks = translatedBlocks,
                                inPlaceReplaceMode = settings.inPlaceReplaceMode,
                                timestampMs = System.currentTimeMillis()
                            )
                        }
                        container.pushHistory("حوار", joinedEnglish, joinedArabic)
                    }
                } else if (subBlocks.isEmpty()) {
                    // Clear old in-place blocks when no text is visible
                    if (container.livePayload.value.blocks.isNotEmpty()) {
                        container.updateLivePayload {
                            it.copy(type = "clear", english = "", arabic = "", blocks = emptyList())
                        }
                    }
                }

                // 2) Optional Secondary Quest / Hint Box
                if (settings.enableQuestBox) {
                    val questEn = container.ocrEngine.recognizeRegion(frame, settings.questRegion)
                    if (container.changeDetector.shouldTranslateQuest(questEn)) {
                        val questAr = container.translateService.translateEnToAr(
                            text = questEn,
                            mode = settings.translateMode,
                            cloudApiKey = settings.cloudApiKey
                        ).getOrNull()

                        if (!questAr.isNullOrBlank()) {
                            container.updateLivePayload {
                                it.copy(
                                    type = "quest",
                                    questEnglish = questEn,
                                    questArabic = questAr,
                                    timestampMs = System.currentTimeMillis()
                                )
                            }
                            container.pushHistory("مهمة", questEn, questAr)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Frame OCR/Translate error", t)
            } finally {
                frame.recycle()
                isProcessingFrame.set(false)
            }
        }
    }

    private fun stopSession() {
        val container = (application as TarjemApplication).container
        container.webRtcManager.onFrameBitmap = null
        container.webRtcManager.disconnect()
        container.localTvServer.stop()
        releaseLocks()
        container.setSessionState(running = false, paused = false)
        container.updateLivePayload {
            it.copy(type = "clear", english = "", arabic = "", questArabic = "", blocks = emptyList())
        }
        overlayController.hide()
    }

    private fun updateNotification(paused: Boolean) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm?.notify(NOTIF_ID, buildNotification(paused))
    }

    private fun buildNotification(paused: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pauseIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TranslationSessionService::class.java).apply { action = ACTION_TOGGLE_PAUSE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, TranslationSessionService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, TarjemApplication.CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(if (paused) getString(R.string.notif_paused) else getString(R.string.notif_running))
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, if (paused) getString(R.string.notif_resume) else getString(R.string.notif_pause), pauseIntent)
            .addAction(0, getString(R.string.notif_stop), stopIntent)
            .build()
    }

    override fun onDestroy() {
        stopSession()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "TranslationSessionSvc"
        private const val NOTIF_ID = 1001

        const val ACTION_START = "com.tarjem.xbox.action.START"
        const val ACTION_START_TV_ONLY = "com.tarjem.xbox.action.START_TV_ONLY"
        const val ACTION_TOGGLE_PAUSE = "com.tarjem.xbox.action.TOGGLE_PAUSE"
        const val ACTION_STOP = "com.tarjem.xbox.action.STOP"

        const val EXTRA_SERVER_ID = "extra_server_id"
        const val EXTRA_DEVICE_NAME = "extra_device_name"
        const val EXTRA_CONSOLE_TYPE = "extra_console_type"

        fun startForConsole(context: Context, console: XboxConsole) {
            val intent = Intent(context, TranslationSessionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SERVER_ID, console.serverId)
                putExtra(EXTRA_DEVICE_NAME, console.deviceName)
                putExtra(EXTRA_CONSOLE_TYPE, console.consoleType)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, TranslationSessionService::class.java).apply {
                action = ACTION_STOP
            })
        }
    }
}
