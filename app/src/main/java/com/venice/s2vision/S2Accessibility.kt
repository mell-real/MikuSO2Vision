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
}CH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        runCatching { wm.addView(v, lp) }
        esp = v
    }

    private fun addMaskPreview() {
        if (maskPreview != null) return
        val v = MaskPreviewView(this)
        val lp = WindowManager.LayoutParams(
            260, 260,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.END
        lp.x = 16
        lp.y = 120
        runCatching { wm.addView(v, lp) }
        maskPreview = v
    }

    private fun addLogo() {
        if (logo != null) return
        val lp = WindowManager.LayoutParams(
            140, 140,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = prefs.getInt("logoX", 48)
        lp.y = prefs.getInt("logoY", 220)

        val v = LogoView(this, wm, lp) { toggleMenu() }
        runCatching { wm.addView(v, lp) }
        logo = v
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun toggleMenu() {
        val cur = menu
        if (cur != null) {
            runCatching { wm.removeView(cur) }
            menu = null
            return
        }
        val v = buildMenu()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.CENTER
        runCatching { wm.addView(v, lp) }
        menu = v
    }

    private fun buildMenu(): View {
        val dm = resources.displayMetrics
        val side = (min(dm.widthPixels, dm.heightPixels) * 0.62f).toInt()

        val root = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(side, side)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(0xF2101014.toInt())
                setStroke(2, COLOR_PRESETS[0])
            }
            setPadding(20, 16, 20, 16)
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        col.addView(TextView(this).apply {
            text = "MIKUVISION"
            setTextColor(COLOR_PRESETS[0])
            textSize = 16f
            setPadding(0, 0, 0, 10)
        })

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 10)
        }
        val tabs = arrayOf("ESP", "AIM", "MISC")
        for (i in tabs.indices) {
            tabsRow.addView(TextView(this).apply {
                text = tabs[i]
                textSize = 13f
                setPadding(20, 8, 20, 8)
                setTextColor(if (i == menuTab) COLOR_PRESETS[0] else 0xFFB8C4C0.toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 14f
                    setColor(if (i == menuTab) 0xFF1E2A26.toInt() else Color.TRANSPARENT)
                }
                setOnClickListener {
                    menuTab = i
                    refreshMenu()
                }
            })
        }
        col.addView(tabsRow)

        val preview = MaskPreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (side * 0.32f).toInt()
            )
            bitmap = maskBitmap
        }
        col.addView(preview)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(content)
        col.addView(scroll)

        fillTab(content)

        col.addView(TextView(this).apply {
            text = "Скрыть"
            setTextColor(0xFFB8C4C0.toInt())
            textSize = 13f
            setPadding(0, 12, 0, 0)
            setOnClickListener { toggleMenu() }
        })

        root.addView(col)
        return root
    }

    private fun refreshMenu() {
        menu?.let {
            runCatching { wm.removeView(it) }
            menu = null
            toggleMenu()
        }
    }

    private fun fillTab(content: LinearLayout) {
        content.removeAllViews()
        when (menuTab) {
            0 -> fillEspTab(content)
            1 -> fillAimTab(content)
            else -> fillMiscTab(content)
        }
    }

    private fun fillEspTab(c: LinearLayout) {
        c.addView(toggle("ESP", "espOn", true) { on ->
            esp?.visibility = if (on) View.VISIBLE else View.GONE
        })
        c.addView(toggle("Линии до центра", "lines", true) { on ->
            esp?.lines = on
            esp?.invalidate()
        })
        c.addView(slider("Толщина", "thick", 1, 10, 3) { v ->
            esp?.thickness = v.toFloat()
            esp?.invalidate()
        })
        c.addView(colorPicker("Цвет ESP", "colorIdx") { col ->
            esp?.color = col
            esp?.invalidate()
        })
        c.addView(toggle("RGB-режим", "useRgb", true) { })
        c.addView(slider("R мин", "rMin", 0, 255, 180) { })
        c.addView(slider("R макс", "rMax", 0, 255, 255) { })
        c.addView(slider("G мин", "gMin", 0, 255, 0) { })
        c.addView(slider("G макс", "gMax", 0, 255, 140) { })
        c.addView(slider("B мин", "bMin", 0, 255, 0) { })
        c.addView(slider("B макс", "bMax", 0, 255, 100) { })
        c.addView(slider("Мин. площадь", "minArea", 100, 5000, 1500) { })
        c.addView(slider("H мин", "hMin", 0, 180, 0) { })
        c.addView(slider("H макс", "hMax", 1, 180, 20) { })
        c.addView(slider("S мин", "sMin", 0, 255, 150) { })
        c.addView(slider("V мин", "vMin", 0, 255, 100) { })
    }

    private fun fillAimTab(c: LinearLayout) {
        c.addView(toggle("Aimbot", "aimOn", false) { })
        c.addView(slider("FOV", "aimFov", 100, 1200, 300) { })
        c.addView(slider("Скорость", "aimSpeed", 20, 300, 90) { })
        c.addView(slider("Задержка мс", "aimDelay", 50, 600, 180) { })
        c.addView(slider("Точка Y %", "aimY", 0, 100, 40) { })
    }

    private fun fillMiscTab(c: LinearLayout) {
        c.addView(TextView(this).apply {
            text = "Кадров: $frames"
            setTextColor(0xFFB8C4C0.toInt())
            textSize = 12f
            setPadding(0, 4, 0, 4)
        })
        c.addView(TextView(this).apply {
            text = "Целей: ${boxes.size}"
            setTextColor(0xFFB8C4C0.toInt())
            textSize = 12f
            setPadding(0, 4, 0, 4)
        })
        c.addView(slider("Интервал мс", "interval", 30, 200, 60) { })
        c.addView(toggle("Тестовый квадрат", "testBox", false) { on ->
            esp?.showTestBox = on
            esp?.invalidate()
        })
        c.addView(toggle("Превью HSV/RGB", "maskPreview", true) { on ->
            maskPreview?.visibility = if (on) View.VISIBLE else View.GONE
        })
    }

    private fun colorPicker(title: String, key: String, onChange: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 10, 0, 0)
        }
        val idx = prefs.getInt(key, 0).coerceIn(0, COLOR_PRESETS.size - 1)
        row.addView(TextView(this).apply {
            text = "$title: ${COLOR_NAMES[idx]}"
            setTextColor(0xFFB8C4C0.toInt())
            textSize = 12f
        })
        val swatches = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 6, 0, 0)
        }
        for (i in COLOR_PRESETS.indices) {
            swatches.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(44, 44).apply { setMargins(4, 0, 4, 0) }
                background = GradientDrawable().apply {
                    cornerRadius = 10f
                    setColor(COLOR_PRESETS[i])
                    setStroke(if (idx == i) 3 else 1, 0xFFFFFFFF.toInt())
                }
                setOnClickListener {
                    prefs.edit().putInt(key, i).apply()
                    onChange(COLOR_PRESETS[i])
                    refreshMenu()
                }
            })
        }
        row.addView(swatches)
        return row
    }

    private fun toggle(title: String, key: String, def: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 8)
        }
        row.addView(TextView(this).apply {
            text = title
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(Switch(this).apply {
            isChecked = prefs.getBoolean(key, def)
            setOnCheckedChangeListener { _: CompoundButton, v: Boolean ->
                prefs.edit().putBoolean(key, v).apply()
                onChange(v)
            }
        })
        return row
    }

    private fun slider(title: String, key: String, min: Int, max: Int, def: Int, onChange: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 10, 0, 0)
        }
        val label = TextView(this).apply {
            text = "$title: ${prefs.getInt(key, def)}"
            setTextColor(0xFFB8C4C0.toInt())
            textSize = 12f
        }
        row.addView(label)
        row.addView(SeekBar(this).apply {
            this.max = max - min
            progress = (prefs.getInt(key, def) - min).coerceIn(0, this.max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                    val real = v + min
                    prefs.edit().putInt(key, real).apply()
                    label.text = "$title: $real"
                    onChange(real)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        return row
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val p = projection ?: return
        teardownDisplay()
        boxes = emptyList()
        esp?.boxes = emptyList()
        buildDisplay(p)
    }

    override fun onDestroy() {
        stopCapture()
        imgThread?.quitSafely()
        imgThread = null
        frameHandler = null
        esp?.let { runCatching { wm.removeView(it) } }
        logo?.let { runCatching { wm.removeView(it) } }
        menu?.let { runCatching { wm.removeView(it) } }
        maskPreview?.let { runCatching { wm.removeView(it) } }
        esp = null
        logo = null
        menu = null
        maskPreview = null
        super.onDestroy()
    }
}
