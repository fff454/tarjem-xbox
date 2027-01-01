package com.tarjem.xbox.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.tarjem.xbox.data.LiveTranslationPayload
import com.tarjem.xbox.data.settings.AppSettings

/**
 * Renders the live Arabic subtitle overlay directly on top of the screen (`SYSTEM_ALERT_WINDOW`).
 * Supports dragging to reposition, click-through lock mode, customizable colors/opacity, and
 * an optional secondary Quest/Hint box.
 */
class FloatingOverlayController(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var subtitleRoot: LinearLayout? = null
    private var arabicView: TextView? = null
    private var englishView: TextView? = null
    private var subtitleParams: WindowManager.LayoutParams? = null

    private var questRoot: LinearLayout? = null
    private var questView: TextView? = null
    private var questParams: WindowManager.LayoutParams? = null

    private var isShown = false
    private var currentSettings = AppSettings()

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    @SuppressLint("ClickableViewAccessibility")
    fun show(settings: AppSettings) {
        currentSettings = settings
        if (!canDrawOverlays()) return
        if (isShown) {
            applySettings(settings)
            return
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // Primary Subtitle Overlay
        val subContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            background = createRoundedBg(settings.backgroundColorHex, settings.backgroundOpacity, dp(14).toFloat())
        }

        val arTv = TextView(context).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_RTL
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(parseColorSafe(settings.textColorHex, Color.WHITE))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, settings.fontSizeSp)
            setShadowLayer(4f, 0f, 2f, Color.BLACK)
            text = ""
        }

        val enTv = TextView(context).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(Color.argb(200, 230, 230, 230))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (settings.fontSizeSp * 0.58f).coerceAtLeast(11f))
            visibility = if (settings.showEnglishOriginal) View.VISIBLE else View.GONE
            setPadding(0, dp(4), 0, 0)
        }

        subContainer.addView(arTv)
        subContainer.addView(enTv)

        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            if (settings.lockOverlayTouch) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0

        val screenHeight = context.resources.displayMetrics.heightPixels
        val subLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            baseFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (screenHeight * settings.subtitleBottomPercent).toInt()
        }

        // Allow vertical dragging when unlocked
        var startY = 0
        var startTouchY = 0f
        subContainer.setOnTouchListener { _, event ->
            if (currentSettings.lockOverlayTouch) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startY = subLp.y
                    startTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = (startTouchY - event.rawY).toInt()
                    subLp.y = (startY + delta).coerceIn(dp(8), screenHeight - dp(120))
                    runCatching { windowManager.updateViewLayout(subContainer, subLp) }
                    true
                }
                else -> false
            }
        }

        // Secondary Quest / Hint Box
        val qContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = createRoundedBg(settings.backgroundColorHex, settings.backgroundOpacity, dp(10).toFloat())
            visibility = View.GONE
        }
        val qLabel = TextView(context).apply {
            text = "مهمة / تلميح"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val qTv = TextView(context).apply {
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (settings.fontSizeSp * 0.72f).coerceAtLeast(13f))
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        qContainer.addView(qLabel)
        qContainer.addView(qTv)

        val qLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(48)
        }

        runCatching {
            windowManager.addView(subContainer, subLp)
            windowManager.addView(qContainer, qLp)
            subtitleRoot = subContainer
            arabicView = arTv
            englishView = enTv
            subtitleParams = subLp
            questRoot = qContainer
            questView = qTv
            questParams = qLp
            subContainer.visibility = View.GONE
            isShown = true
        }
    }

    fun applySettings(settings: AppSettings) {
        currentSettings = settings
        val root = subtitleRoot ?: return
        val arTv = arabicView ?: return
        val enTv = englishView ?: return
        val subLp = subtitleParams ?: return

        root.background = createRoundedBg(settings.backgroundColorHex, settings.backgroundOpacity, dp(14).toFloat())
        arTv.setTextColor(parseColorSafe(settings.textColorHex, Color.WHITE))
        arTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, settings.fontSizeSp)
        enTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, (settings.fontSizeSp * 0.58f).coerceAtLeast(11f))
        enTv.visibility = if (settings.showEnglishOriginal) View.VISIBLE else View.GONE

        val screenHeight = context.resources.displayMetrics.heightPixels
        subLp.y = (screenHeight * settings.subtitleBottomPercent).toInt()
        subLp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            if (settings.lockOverlayTouch) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0
        runCatching { windowManager.updateViewLayout(root, subLp) }

        questRoot?.background = createRoundedBg(settings.backgroundColorHex, settings.backgroundOpacity, dp(10).toFloat())
        questView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, (settings.fontSizeSp * 0.72f).coerceAtLeast(13f))
    }

    fun update(payload: LiveTranslationPayload) {
        if (!isShown) return
        val root = subtitleRoot ?: return
        val arTv = arabicView ?: return
        val enTv = englishView ?: return

        if (payload.arabic.isNotBlank()) {
            arTv.text = payload.arabic
            enTv.text = payload.english
            enTv.visibility = if (currentSettings.showEnglishOriginal && payload.english.isNotBlank()) {
                View.VISIBLE
            } else {
                View.GONE
            }
            root.visibility = View.VISIBLE
        } else if (payload.type == "clear") {
            root.visibility = View.GONE
        }

        val qRoot = questRoot ?: return
        val qTv = questView ?: return
        if (currentSettings.enableQuestBox && payload.questArabic.isNotBlank()) {
            qTv.text = payload.questArabic
            qRoot.visibility = View.VISIBLE
        } else {
            qRoot.visibility = View.GONE
        }
    }

    fun hide() {
        subtitleRoot?.let { runCatching { windowManager.removeView(it) } }
        questRoot?.let { runCatching { windowManager.removeView(it) } }
        subtitleRoot = null
        questRoot = null
        arabicView = null
        englishView = null
        questView = null
        isShown = false
    }

    private fun createRoundedBg(colorHex: String, opacity: Float, radiusPx: Float): GradientDrawable {
        val base = parseColorSafe(colorHex, Color.BLACK)
        val alpha = (opacity.coerceIn(0f, 1f) * 255).toInt()
        val argb = Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
        return GradientDrawable().apply {
            setColor(argb)
            cornerRadius = radiusPx
        }
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int =
        runCatching { Color.parseColor(hex) }.getOrDefault(fallback)

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
