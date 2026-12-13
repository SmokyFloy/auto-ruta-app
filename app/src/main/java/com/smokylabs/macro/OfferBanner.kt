package com.smokylabs.macro

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

internal class OfferBanner(private val service: AccessibilityService) {
    private val timer = Handler(Looper.getMainLooper())
    private var current: TextView? = null
    private val wm get() = service.getSystemService(WindowManager::class.java)
    fun hide() {
        timer.removeCallbacksAndMessages(null)
        current?.let { runCatching { wm.removeViewImmediate(it) } }
        current = null
    }

    fun show(message: String, warning: Boolean = false) {
        hide()
        val d = service.resources.displayMetrics.density
        val label = TextView(service).apply {
            text = "AutoRuta  ·  $message"
            textSize = 15f
            setTextColor(-1)
            setPadding((15*d).toInt(), (9*d).toInt(), (15*d).toInt(), (9*d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 18*d
                setColor(if (warning) 0xff963717.toInt() else 0xff064c48.toInt())
            }
        }
        val p = WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (64*d).toInt()
        }
        runCatching { wm.addView(label,p) }.onSuccess {
            current = label
            timer.postDelayed({ hide() }, 2600L)
        }.onFailure { AutoRutaLogger.log(service,"banner_unavailable") }
    }
}
