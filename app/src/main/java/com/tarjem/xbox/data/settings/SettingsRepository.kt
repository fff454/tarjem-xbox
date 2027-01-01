package com.tarjem.xbox.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tarjem.xbox.data.ocr.CaptureRegion
import com.tarjem.xbox.data.translate.TranslationEngineMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "tarjem_xbox_settings")

/**
 * Full user customization for subtitles, OCR regions, TV server, and Google Translate engine.
 */
data class AppSettings(
    val fontSizeSp: Float = 22f,
    val textColorHex: String = "#FFFFFF",
    val backgroundColorHex: String = "#000000",
    val backgroundOpacity: Float = 0.72f,
    val subtitleBottomPercent: Float = 0.08f,
    val showEnglishOriginal: Boolean = false,
    val enableOverlayAboveScreen: Boolean = true,
    val inPlaceReplaceMode: Boolean = true,
    val enableQuestBox: Boolean = false,
    val lockOverlayTouch: Boolean = false,
    val captureIntervalMs: Int = 750,
    val tvServerPort: Int = 8787,
    val translateMode: TranslationEngineMode = TranslationEngineMode.FREE_GOOGLE,
    val cloudApiKey: String = "",
    val subtitleRegion: CaptureRegion = CaptureRegion.DEFAULT_SUBTITLE,
    val questRegion: CaptureRegion = CaptureRegion.DEFAULT_QUEST,
    val lastConsoleServerId: String = ""
)

class SettingsRepository(private val context: Context) {

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { p ->
        AppSettings(
            fontSizeSp = p[KEY_FONT_SIZE] ?: 22f,
            textColorHex = p[KEY_TEXT_COLOR] ?: "#FFFFFF",
            backgroundColorHex = p[KEY_BG_COLOR] ?: "#000000",
            backgroundOpacity = p[KEY_BG_OPACITY] ?: 0.72f,
            subtitleBottomPercent = p[KEY_BOTTOM_PCT] ?: 0.08f,
            showEnglishOriginal = p[KEY_SHOW_EN] ?: false,
            enableOverlayAboveScreen = p[KEY_OVERLAY_ENABLED] ?: true,
            inPlaceReplaceMode = p[KEY_IN_PLACE_MODE] ?: true,
            enableQuestBox = p[KEY_QUEST_ENABLED] ?: false,
            lockOverlayTouch = p[KEY_LOCK_TOUCH] ?: false,
            captureIntervalMs = p[KEY_CAPTURE_INTERVAL] ?: 750,
            tvServerPort = p[KEY_TV_PORT] ?: 8787,
            translateMode = runCatching {
                TranslationEngineMode.valueOf(p[KEY_TRANSLATE_MODE] ?: TranslationEngineMode.FREE_GOOGLE.name)
            }.getOrDefault(TranslationEngineMode.FREE_GOOGLE),
            cloudApiKey = p[KEY_CLOUD_API_KEY] ?: "",
            subtitleRegion = CaptureRegion(
                left = p[KEY_SUB_L] ?: CaptureRegion.DEFAULT_SUBTITLE.left,
                top = p[KEY_SUB_T] ?: CaptureRegion.DEFAULT_SUBTITLE.top,
                right = p[KEY_SUB_R] ?: CaptureRegion.DEFAULT_SUBTITLE.right,
                bottom = p[KEY_SUB_B] ?: CaptureRegion.DEFAULT_SUBTITLE.bottom
            ).clamped(),
            questRegion = CaptureRegion(
                left = p[KEY_QST_L] ?: CaptureRegion.DEFAULT_QUEST.left,
                top = p[KEY_QST_T] ?: CaptureRegion.DEFAULT_QUEST.top,
                right = p[KEY_QST_R] ?: CaptureRegion.DEFAULT_QUEST.right,
                bottom = p[KEY_QST_B] ?: CaptureRegion.DEFAULT_QUEST.bottom
            ).clamped(),
            lastConsoleServerId = p[KEY_LAST_CONSOLE_ID] ?: ""
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { p ->
            val current = AppSettings(
                fontSizeSp = p[KEY_FONT_SIZE] ?: 22f,
                textColorHex = p[KEY_TEXT_COLOR] ?: "#FFFFFF",
                backgroundColorHex = p[KEY_BG_COLOR] ?: "#000000",
                backgroundOpacity = p[KEY_BG_OPACITY] ?: 0.72f,
                subtitleBottomPercent = p[KEY_BOTTOM_PCT] ?: 0.08f,
                showEnglishOriginal = p[KEY_SHOW_EN] ?: false,
                enableOverlayAboveScreen = p[KEY_OVERLAY_ENABLED] ?: true,
                inPlaceReplaceMode = p[KEY_IN_PLACE_MODE] ?: true,
                enableQuestBox = p[KEY_QUEST_ENABLED] ?: false,
                lockOverlayTouch = p[KEY_LOCK_TOUCH] ?: false,
                captureIntervalMs = p[KEY_CAPTURE_INTERVAL] ?: 750,
                tvServerPort = p[KEY_TV_PORT] ?: 8787,
                translateMode = runCatching {
                    TranslationEngineMode.valueOf(p[KEY_TRANSLATE_MODE] ?: TranslationEngineMode.FREE_GOOGLE.name)
                }.getOrDefault(TranslationEngineMode.FREE_GOOGLE),
                cloudApiKey = p[KEY_CLOUD_API_KEY] ?: "",
                subtitleRegion = CaptureRegion(
                    p[KEY_SUB_L] ?: CaptureRegion.DEFAULT_SUBTITLE.left,
                    p[KEY_SUB_T] ?: CaptureRegion.DEFAULT_SUBTITLE.top,
                    p[KEY_SUB_R] ?: CaptureRegion.DEFAULT_SUBTITLE.right,
                    p[KEY_SUB_B] ?: CaptureRegion.DEFAULT_SUBTITLE.bottom
                ),
                questRegion = CaptureRegion(
                    p[KEY_QST_L] ?: CaptureRegion.DEFAULT_QUEST.left,
                    p[KEY_QST_T] ?: CaptureRegion.DEFAULT_QUEST.top,
                    p[KEY_QST_R] ?: CaptureRegion.DEFAULT_QUEST.right,
                    p[KEY_QST_B] ?: CaptureRegion.DEFAULT_QUEST.bottom
                ),
                lastConsoleServerId = p[KEY_LAST_CONSOLE_ID] ?: ""
            )
            val next = transform(current)
            p[KEY_FONT_SIZE] = next.fontSizeSp
            p[KEY_TEXT_COLOR] = next.textColorHex
            p[KEY_BG_COLOR] = next.backgroundColorHex
            p[KEY_BG_OPACITY] = next.backgroundOpacity
            p[KEY_BOTTOM_PCT] = next.subtitleBottomPercent
            p[KEY_SHOW_EN] = next.showEnglishOriginal
            p[KEY_OVERLAY_ENABLED] = next.enableOverlayAboveScreen
            p[KEY_IN_PLACE_MODE] = next.inPlaceReplaceMode
            p[KEY_QUEST_ENABLED] = next.enableQuestBox
            p[KEY_LOCK_TOUCH] = next.lockOverlayTouch
            p[KEY_CAPTURE_INTERVAL] = next.captureIntervalMs
            p[KEY_TV_PORT] = next.tvServerPort
            p[KEY_TRANSLATE_MODE] = next.translateMode.name
            p[KEY_CLOUD_API_KEY] = next.cloudApiKey
            val sub = next.subtitleRegion.clamped()
            p[KEY_SUB_L] = sub.left; p[KEY_SUB_T] = sub.top; p[KEY_SUB_R] = sub.right; p[KEY_SUB_B] = sub.bottom
            val qst = next.questRegion.clamped()
            p[KEY_QST_L] = qst.left; p[KEY_QST_T] = qst.top; p[KEY_QST_R] = qst.right; p[KEY_QST_B] = qst.bottom
            p[KEY_LAST_CONSOLE_ID] = next.lastConsoleServerId
        }
    }

    companion object {
        private val KEY_FONT_SIZE = floatPreferencesKey("font_size_sp")
        private val KEY_TEXT_COLOR = stringPreferencesKey("text_color_hex")
        private val KEY_BG_COLOR = stringPreferencesKey("bg_color_hex")
        private val KEY_BG_OPACITY = floatPreferencesKey("bg_opacity")
        private val KEY_BOTTOM_PCT = floatPreferencesKey("subtitle_bottom_pct")
        private val KEY_SHOW_EN = booleanPreferencesKey("show_english_original")
        private val KEY_OVERLAY_ENABLED = booleanPreferencesKey("enable_overlay_above_screen")
        private val KEY_IN_PLACE_MODE = booleanPreferencesKey("in_place_replace_mode")
        private val KEY_QUEST_ENABLED = booleanPreferencesKey("enable_quest_box")
        private val KEY_LOCK_TOUCH = booleanPreferencesKey("lock_overlay_touch")
        private val KEY_CAPTURE_INTERVAL = intPreferencesKey("capture_interval_ms")
        private val KEY_TV_PORT = intPreferencesKey("tv_server_port")
        private val KEY_TRANSLATE_MODE = stringPreferencesKey("translate_mode")
        private val KEY_CLOUD_API_KEY = stringPreferencesKey("cloud_api_key")
        private val KEY_SUB_L = floatPreferencesKey("sub_l")
        private val KEY_SUB_T = floatPreferencesKey("sub_t")
        private val KEY_SUB_R = floatPreferencesKey("sub_r")
        private val KEY_SUB_B = floatPreferencesKey("sub_b")
        private val KEY_QST_L = floatPreferencesKey("qst_l")
        private val KEY_QST_T = floatPreferencesKey("qst_t")
        private val KEY_QST_R = floatPreferencesKey("qst_r")
        private val KEY_QST_B = floatPreferencesKey("qst_b")
        private val KEY_LAST_CONSOLE_ID = stringPreferencesKey("last_console_server_id")
    }
}
