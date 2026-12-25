package com.venice.s2vision

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager

class S2Accessibility : AccessibilityService() {

    companion object {
        @Volatile
        private var inst: S2Accessibility? = null
        private val main = Handler(Looper.getMainLooper())

        // Для совместимости с кодом OverlayService
        var instance: S2Accessibility?
            get() = inst
            set(value) { inst = value }

        fun enabled(ctx: Context): Boolean {
            if (inst != null) return true

            val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val listed = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any { it.resolveInfo?.serviceInfo?.packageName == ctx.packageName }
            if (listed == true) return true

            val flat = Settings.Secure.getString(
                ctx.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return flat.split(':').any { it.substringBefore('/') == ctx.packageName }
        }

        fun tap(x: Float, y: Float) {
            val s = inst ?: return
            main.post {
                val path = Path().apply { moveTo(x, y) }
                val g = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 40))
                    .build()
                runCatching { s.dispatchGesture(g, null, null) }
            }
        }

        // Плавное наведение прицела: свайп от центра/прошлой точки к цели
        fun aimAt(x: Float, y: Float, durationMs: Long = 90) {
            val s = inst ?: return
            main.post {
                val dm = s.resources.displayMetrics
                val startX = s.lastX.takeIf { it >= 0f } ?: (dm.widthPixels / 2f)
                val startY = s.lastY.takeIf { it >= 0f } ?: (dm.heightPixels / 2f)
                val path = Path().apply {
                    moveTo(startX, startY)
                    lineTo(x, y)
                }
                val g = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(16)))
                    .build()
                runCatching { s.dispatchGesture(g, null, null) }
                s.lastX = x
                s.lastY = y
            }
        }
    }

    private var lastX = -1f
    private var lastY = -1f

    override fun onServiceConnected() {
        super.onServiceConnected()
        inst = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        inst = null
        return super.onUnbind(intent)
    }
}
