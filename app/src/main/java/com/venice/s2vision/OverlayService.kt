package com.venice.s2vision

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.hypot
import kotlin.math.min

class OverlayService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "rc"
        const val EXTRA_DATA = "data"
        private const val CH = "s2v"
        private const val NID = 0x52

        private val COLOR_PRESETS = intArrayOf(
            0xFF38E0A0.toInt(),
            0xFFFF3B30.toInt(),
            0xFF00E5FF.toInt(),
            0xFFFFD60A.toInt(),
            0xFFAF52DE.toInt(),
            0xFFFFFFFF.toInt()
        )
        private val COLOR_NAMES = arrayOf("Мятный", "Красный", "Голубой", "Жёлтый", "Фиолетовый", "Белый")
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: android.content.SharedPreferences

    private var logo: LogoView? = null
    private var esp: EspView? = null
    private var maskPreview: MaskPreviewView? = null
    private var maskBitmap: Bitmap? = null
    private var menu: View? = null
    private var menuTab = 0
    private var borderAnimator: ValueAnimator? = null

    private var imgW = 1
    private var imgH = 1

    private val main = Handler(Looper.getMainLooper())

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var imgThread: HandlerThread? = null
    private var frameHandler: Handler? = null

    private var lastFrame = 0L
    private var lastAim = 0L
    private var frames = 0L
    private var imageCallbacks = 0L
    private var lastNoImageLog = 0L
    private var boxes: List<Pair<Vision.Box, Long>> = emptyList()

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        android.util.Log.i("S2V-CAPTURE", "service onCreate; sdk=${Build.VERSION.SDK_INT}")
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)

        val ok = runCatching { System.loadLibrary("opencv_java4") }.isSuccess ||
                runCatching { org.opencv.android.OpenCVLoader.initDebug() }.getOrDefault(false)
        if (!ok) stopSelf()

        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        maskBitmap = Bitmap.createBitmap(m.widthPixels, m.heightPixels, Bitmap.Config.ARGB_8888)

        addEsp()
        addLogo()
        addMaskPreview()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rc = intent?.getIntExtra(EXTRA_RESULT_CODE, -1) ?: -1
        val data = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else
            @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)

        // Android 14+ requires the mediaProjection foreground-service type
        // to be active before getMediaProjection() is called.
        android.util.Log.i("S2V-CAPTURE", "onStartCommand: resultCodeValid=${rc != -1}, dataPresent=${data != null}, projectionActive=${projection != null}")
        foreground(rc != -1 && data != null)
        if (projection == null && rc != -1 && data != null) startCapture(rc, data)
        else if (rc == -1 || data == null) android.util.Log.w("S2V-CAPTURE", "capture start skipped: missing projection permission result")
        return START_STICKY
    }

    private fun startCapture(rc: Int, data: Intent) {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = try {
            mpm.getMediaProjection(rc, data)
        } catch (e: Exception) {
            android.util.Log.e("S2V", "MediaProjection initialization failed", e)
            return
        }
        projection = p
        android.util.Log.i("S2V-CAPTURE", "MediaProjection created successfully")
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                android.util.Log.w("S2V-CAPTURE", "MediaProjection callback: onStop")
                stopCapture()
            }
        }, main)
        buildDisplay(p)
    }

    @SuppressLint("WrongConstant")
    private fun buildDisplay(p: MediaProjection) {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        imgW = m.widthPixels
        imgH = m.heightPixels

        if (imgThread == null) {
            imgThread = HandlerThread("s2v-frames").also { it.start() }
            frameHandler = Handler(imgThread!!.looper)
        }

        val r = ImageReader.newInstance(imgW, imgH, PixelFormat.RGBA_8888, 2)
        reader = r
        android.util.Log.i("S2V-CAPTURE", "ImageReader created: ${imgW}x${imgH}, format=RGBA_8888")
        r.setOnImageAvailableListener({ onFrame(it) }, frameHandler)

        display = p.createVirtualDisplay(
            "s2v", imgW, imgH, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, frameHandler
        )

        android.util.Log.i("S2V-CAPTURE", "VirtualDisplay creation result: ${display != null}; size=${imgW}x${imgH}")
        main.post { esp?.let { it.imgW = imgW; it.imgH = imgH; it.invalidate() } }
    }

    private fun onFrame(r: ImageReader) {
        imageCallbacks++
        val img = try {
            r.acquireLatestImage()
        } catch (e: Exception) {
            android.util.Log.e("S2V-CAPTURE", "acquireLatestImage failed", e)
            null
        }
        if (img == null) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastNoImageLog >= 5000L) {
                lastNoImageLog = now
                android.util.Log.w("S2V-CAPTURE", "ImageReader callback without image; callbacks=$imageCallbacks, frames=$frames")
            }
            return
        }
        try {
            val now = SystemClock.elapsedRealtime()
            frames++ // Count every frame received from ImageReader, even if processing fails.
            if (now - lastFrame < prefs.getInt("interval", 60)) return
            lastFrame = now

            val bmp = toBitmap(img)

            val found = Vision.detect(
                bmp,
                prefs.getInt("minArea", 1500).toDouble(),
                prefs.getBoolean("useRgb", true),
                prefs.getInt("rMin", 180),
                prefs.getInt("rMax", 255),
                prefs.getInt("gMin", 0),
                prefs.getInt("gMax", 140),
                prefs.getInt("bMin", 0),
                prefs.getInt("bMax", 100),
                prefs.getInt("hMin", 0),
                prefs.getInt("hMax", 20),
                prefs.getInt("sMin", 150),
                prefs.getInt("vMin", 100),
                maskBitmap
            )
            bmp.recycle()

            boxes = found.map { it to now }
            esp?.boxes = boxes
            main.post { esp?.invalidate() }
            main.post { maskPreview?.bitmap = maskBitmap }

            if (prefs.getBoolean("aimOn", false)) {
                val aimDelay = prefs.getInt("aimDelay", 180)
                if (now - lastAim >= aimDelay) {
                    val box = pickTarget(found)
                    if (box != null) {
                        val cx = box.x + box.w / 2f
                        val cy = box.y + box.h * prefs.getInt("aimY", 40) / 100f
                        val dur = prefs.getInt("aimSpeed", 90).toLong()
                        val fov = prefs.getInt("aimFov", 300).toFloat()
                        val dist = hypot(cx - imgW / 2f, cy - imgH / 2f)
                        if (dist <= fov) {
                            S2Accessibility.aimAt(cx, cy, dur)
                            lastAim = now
                        }
                    }
                }
            }

            if (frames % 30 == 0L) {
                android.util.Log.i("S2V-CAPTURE", "frames received=$frames; callbacks=$imageCallbacks; image=${img.width}x${img.height}")
            }
        } catch (e: Throwable) {
            android.util.Log.e("S2V", "Frame capture/processing failed", e)
        } finally {
            img.close()
        }
    }

    private fun pickTarget(list: List<Vision.Box>): Vision.Box? {
        if (list.isEmpty()) return null
        val cx = imgW / 2f
        val cy = imgH / 2f
        return list.minByOrNull { b ->
            val bx = b.x + b.w / 2f
            val by = b.y + b.h / 2f
            hypot(bx - cx, by - cy)
        }
    }

    private fun toBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val rowStride = plane.rowStride
        val pixStride = plane.pixelStride
        val w = img.width
        val h = img.height
        val padded = rowStride / pixStride
        val raw = Bitmap.createBitmap(padded, h, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(plane.buffer)
        if (padded == w) return raw
        val out = Bitmap.createBitmap(raw, 0, 0, w, h)
        raw.recycle()
        return out
    }

    private fun teardownDisplay() {
        android.util.Log.i("S2V-CAPTURE", "teardown display; frames=$frames, callbacks=$imageCallbacks")
        reader?.setOnImageAvailableListener(null, null)
        reader?.close()
        reader = null
        display?.release()
        display = null
    }

    private fun stopCapture() {
        android.util.Log.i("S2V-CAPTURE", "stopCapture requested")
        teardownDisplay()
        runCatching { projection?.stop() }
        projection = null
    }

    private fun foreground(requireProjectionType: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CH) == null) {
                nm.createNotificationChannel(NotificationChannel(CH, "MikuSO2Vision", NotificationManager.IMPORTANCE_LOW))
            }
        }
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this))
            .setContentTitle("MikuSO2Vision")
            .setContentText("ESP + Aimbot активен")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            val type = if (requireProjectionType || projection != null) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            if (runCatching { startForeground(NID, n, type) }.isFailure) startForeground(NID, n)
        } else {
            startForeground(NID, n)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addEsp() {
        if (esp != null) return
        val v = EspView(this)
        v.imgW = imgW
        v.imgH = imgH
        v.thickness = prefs.getInt("thick", 3).toFloat()
        v.lines = prefs.getBoolean("lines", true)
        v.color = COLOR_PRESETS[prefs.getInt("colorIdx", 0).coerceIn(0, COLOR_PRESETS.size - 1)]
        v.showTestBox = prefs.getBoolean("testBox", false)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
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
            borderAnimator?.cancel()
            borderAnimator = null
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
        animateMenuBorder(v)
    }

    private fun animateMenuBorder(view: View) {
        borderAnimator?.cancel()
        val drawable = view.background as? GradientDrawable ?: return
        borderAnimator = ValueAnimator.ofArgb(0xFFFF354D.toInt(), Color.WHITE).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { animation ->
                drawable.setStroke(2, animation.animatedValue as Int)
                view.invalidate()
            }
            start()
        }
    }

    private fun buildMenu(): View {
        val dm = resources.displayMetrics
        // 4:3 menu: keep it compact enough for portrait screens while preserving a wide layout.
        val menuWidth = (min(dm.widthPixels, dm.heightPixels) * 0.88f).toInt()
        val menuHeight = (menuWidth * 3f / 4f).toInt()

        val root = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(menuWidth, menuHeight)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(0xF208080A.toInt())
                setStroke(2, 0xFFFF354D.toInt())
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
            text = "MIKUSO2VISION"
            setTextColor(0xFFFF354D.toInt())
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
                setTextColor(if (i == menuTab) Color.WHITE else 0xFFB8B8BE.toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 14f
                    setColor(if (i == menuTab) 0xFF8F1728.toInt() else Color.TRANSPARENT)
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
                (menuHeight * 0.24f).toInt()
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
        c.addView(hint("ESP отображает найденные цветовые области поверх экрана. Выбери цвет и настрой диапазон RGB."))

        // Main controls and RGB tuning stay side by side.
        val columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f)
            setPadding(0, 0, 10, 0)
        }
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f)
            setPadding(10, 10, 10, 10)
            background = GradientDrawable().apply {
                cornerRadius = 14f
                setColor(0xFF151518.toInt())
                setStroke(1, 0xFF8F1728.toInt())
            }
        }

        left.addView(sectionTitle("Внешний вид"))
        left.addView(toggle("Показывать ESP", "espOn", true) { on ->
            esp?.visibility = if (on) View.VISIBLE else View.GONE
        })

        left.addView(toggle("Линии до центра", "lines", true) { on ->
            esp?.lines = on
            esp?.invalidate()
        })
        left.addView(slider("Толщина", "thick", 1, 10, 3) { v ->
            esp?.thickness = v.toFloat()
            esp?.invalidate()
        })
        left.addView(colorPicker("Цвет рамок", "colorIdx") { col ->
            esp?.color = col
            esp?.invalidate()
        })
        left.addView(slider("Мин. площадь", "minArea", 100, 5000, 1500) { })

        left.addView(sectionTitle("Демо силуэта"))
        left.addView(hint("Только декоративный предпросмотр синтетической фигуры. Не анализирует игровой экран."))
        val silhouettePreview = SilhouettePreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 190
            ).apply { topMargin = 6; bottomMargin = 8 }
            visibility = if (prefs.getBoolean("silhouettePreview", true)) View.VISIBLE else View.GONE
        }
        left.addView(toggle("Показывать силуэт", "silhouettePreview", true) { on ->
            silhouettePreview.visibility = if (on) View.VISIBLE else View.GONE
        })
        left.addView(silhouettePreview)

        right.addView(TextView(this).apply {
            text = "RGB • ДИАПАЗОН"
            setTextColor(0xFFFF354D.toInt())
            textSize = 11f
            setPadding(0, 0, 0, 8)
        })
        val rgbSwatch = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 34
            ).apply { bottomMargin = 8 }
            background = GradientDrawable().apply {
                cornerRadius = 8f
                setColor(Color.rgb(
                    (prefs.getInt("rMin", 180) + prefs.getInt("rMax", 255)) / 2,
                    (prefs.getInt("gMin", 0) + prefs.getInt("gMax", 140)) / 2,
                    (prefs.getInt("bMin", 0) + prefs.getInt("bMax", 100)) / 2
                ))
                setStroke(1, Color.WHITE)
            }
        }
        right.addView(rgbSwatch)
        val rgbSummary = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 10f
            setPadding(0, 0, 0, 6)
        }
        right.addView(rgbSummary)

        fun updateRgbPreview() {
            val r0 = prefs.getInt("rMin", 180)
            val r1 = prefs.getInt("rMax", 255)
            val g0 = prefs.getInt("gMin", 0)
            val g1 = prefs.getInt("gMax", 140)
            val b0 = prefs.getInt("bMin", 0)
            val b1 = prefs.getInt("bMax", 100)
            val sample = Color.rgb((r0 + r1) / 2, (g0 + g1) / 2, (b0 + b1) / 2)
            (rgbSwatch.background as? GradientDrawable)?.setColor(sample)
            rgbSummary.text = "R $r0–$r1\nG $g0–$g1\nB $b0–$b1"
        }
        right.addView(toggle("RGB активен", "useRgb", true) { })
        right.addView(slider("R мин", "rMin", 0, 255, 180) { updateRgbPreview() })
        right.addView(slider("R макс", "rMax", 0, 255, 255) { updateRgbPreview() })
        right.addView(slider("G мин", "gMin", 0, 255, 0) { updateRgbPreview() })
        right.addView(slider("G макс", "gMax", 0, 255, 140) { updateRgbPreview() })
        right.addView(slider("B мин", "bMin", 0, 255, 0) { updateRgbPreview() })
        right.addView(slider("B макс", "bMax", 0, 255, 100) { updateRgbPreview() })
        updateRgbPreview()

        columns.addView(left)
        columns.addView(right)
        c.addView(columns)

        c.addView(sectionTitle("Распознавание HSV"))
        c.addView(hint("HSV используется, когда RGB-режим выключен."))
        c.addView(slider("H мин", "hMin", 0, 180, 0) { })
        c.addView(slider("H макс", "hMax", 1, 180, 20) { })
        c.addView(slider("S мин", "sMin", 0, 255, 150) { })
        c.addView(slider("V мин", "vMin", 0, 255, 100) { })
    }

    private fun fillAimTab(c: LinearLayout) {
        c.addView(hint("Настройки вкладки AIM. Меняй параметры постепенно: FOV задаёт область вокруг центра, а задержка — интервал обновления."))
        c.addView(toggle("Автонаведение", "aimOn", false) { })
        c.addView(slider("FOV", "aimFov", 100, 1200, 300) { })
        c.addView(slider("Скорость", "aimSpeed", 20, 300, 90) { })
        c.addView(slider("Задержка мс", "aimDelay", 50, 600, 180) { })
        c.addView(slider("Точка Y %", "aimY", 0, 100, 40) { })
    }

    private fun fillMiscTab(c: LinearLayout) {
        c.addView(hint("Дополнительные параметры, диагностика и отображение тестовых элементов."))
        c.addView(sectionTitle("Статистика"))
        c.addView(TextView(this).apply {
            text = "Кадров: $frames"
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(0, 4, 0, 4)
        })
        c.addView(TextView(this).apply {
            text = "Целей: ${boxes.size}"
            setTextColor(0xFFB8C4C0.toInt())
            textSize = 12f
            setPadding(0, 4, 0, 4)
        })
        c.addView(sectionTitle("Отладка и отображение"))
        c.addView(slider("Интервал мс", "interval", 30, 200, 60) { })
        c.addView(toggle("Тестовый квадрат", "testBox", false) { on ->
            esp?.showTestBox = on
            esp?.invalidate()
        })
        c.addView(toggle("Превью маски", "maskPreview", true) { on ->
            maskPreview?.visibility = if (on) View.VISIBLE else View.GONE
        })
    }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title.uppercase()
        setTextColor(0xFFFF354D.toInt())
        textSize = 11f
        setPadding(0, 14, 0, 4)
    }

    private fun hint(message: String): TextView = TextView(this).apply {
        text = message
        setTextColor(0xFFB8B8BE.toInt())
        textSize = 11f
        setPadding(0, 2, 0, 12)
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
        android.util.Log.i("S2V-CAPTURE", "service onDestroy; frames=$frames, callbacks=$imageCallbacks")
        stopCapture()
        imgThread?.quitSafely()
        imgThread = null
        frameHandler = null
        esp?.let { runCatching { wm.removeView(it) } }
        logo?.let { runCatching { wm.removeView(it) } }
        borderAnimator?.cancel()
        borderAnimator = null
        menu?.let { runCatching { wm.removeView(it) } }
        maskPreview?.let { runCatching { wm.removeView(it) } }
        esp = null
        logo = null
        menu = null
        maskPreview = null
        super.onDestroy()
    }
}
            
