package com.venice.s2vision

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageInstaller
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

class MainActivity : Activity() {

    companion object {
        private const val REQ_PROJ = 1001
        private const val REQ_NOTIF = 1002
        private val OK = Color.parseColor("#38E0A0")
        private val BAD = Color.parseColor("#FF6B6B")
    }

    private lateinit var accStatus: TextView
    private lateinit var ovlStatus: TextView
    private lateinit var startBtn: Button
    private lateinit var log: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }

        col.addView(TextView(this).apply {
            text = "MIKUSO2VISION"
            setTextColor(OK)
            textSize = 22f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 32)
        })

        col.addView(TextView(this).apply {
            text = "Настрой разрешения, затем запусти оверлей."
            setTextColor(Color.parseColor("#B8C4C0"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(12, 0, 12, 24)
        })

        accStatus = statusRow(col, "Спец. возможности")
        ovlStatus = statusRow(col, "Оверлей")

        col.addView(space(28))

        col.addView(button("1 · Разрешить оверлей") { openOverlay() })
        col.addView(button("2 · Включить Accessibility") { openAccessibility() })

        startBtn = button("3 · СТАРТ") { start() }
        col.addView(startBtn)

        col.addView(button("4 · СТОП") { stop() })
        col.addView(button("5 · ПРОВЕРИТЬ ОБНОВЛЕНИЯ") { checkForUpdates() })

        log = TextView(this).apply {
            setTextColor(Color.parseColor("#B8C4C0"))
            textSize = 12f
            setPadding(0, 28, 0, 0)
        }
        col.addView(log)

        setContentView(ScrollView(this).apply { addView(col) })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val acc = S2Accessibility.enabled(this)
        accStatus.text = if (acc) "да" else "нет"
        accStatus.setTextColor(if (acc) OK else BAD)

        val ovl = Settings.canDrawOverlays(this)
        ovlStatus.text = if (ovl) "да" else "нет"
        ovlStatus.setTextColor(if (ovl) OK else BAD)

        startBtn.isEnabled = acc && ovl
    }

    private fun openOverlay() {
        val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        runCatching { startActivity(i) }.onFailure { note("Нет экрана разрешений оверлея") }
    }

    private fun openAccessibility() {
        val direct = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .setData(Uri.parse("package:$packageName"))
        runCatching { startActivity(direct) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .onFailure { note("Нет экрана спец. возможностей") }
        }
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            note("Сначала разреши оверлей")
            openOverlay()
            return
        }
        if (!S2Accessibility.enabled(this)) {
            note("Сначала включи Accessibility")
            openAccessibility()
            return
        }

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJ)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJ) return
        if (resultCode != RESULT_OK || data == null) {
            note("Захват экрана отклонён")
            return
        }

        val i = Intent(this, OverlayService::class.java)
            .putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(OverlayService.EXTRA_DATA, data)

        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        note("ESP запущен")
        moveTaskToBack(true)
    }

    private fun checkForUpdates() {
        log.text = "Проверяю последнюю сборку GitHub Actions…"
        Thread {
            try {
                val connection = (URL("https://api.github.com/repos/mell-real/MikuSO2Vision/releases/latest")
                    .openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "MikuSO2Vision-Updater")
                }
                val release = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                connection.disconnect()

                val tag = release.optString("tag_name")
                val remoteCode = tag.substringAfterLast("-").toLongOrNull()
                    ?: throw IllegalStateException("Не удалось определить номер версии")
                val currentCode = if (Build.VERSION.SDK_INT >= 28) {
                    packageManager.getPackageInfo(packageName, 0).longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
                }

                if (remoteCode <= currentCode) {
                    runOnUiThread { note("Установлена последняя версия (build $currentCode)") }
                    return@Thread
                }

                val assets = release.optJSONArray("assets")
                    ?: throw IllegalStateException("В релизе нет APK")
                var downloadUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name") == "MikuSO2Vision.apk") {
                        downloadUrl = asset.optString("browser_download_url")
                        break
                    }
                }
                val apkUrl = downloadUrl ?: throw IllegalStateException("APK не найден в последнем релизе")

                runOnUiThread { note("Найдена версия build $remoteCode. Загружаю APK…") }
                val download = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", "MikuSO2Vision-Updater")
                }
                val apk = File(cacheDir, "MikuSO2Vision-update.apk")
                download.inputStream.use { input ->
                    FileOutputStream(apk).use { output -> input.copyTo(output) }
                }
                download.disconnect()
                if (!apk.exists() || apk.length() < 1024) {
                    throw IllegalStateException("Загруженный APK повреждён или пуст")
                }
                runOnUiThread {
                    note("APK загружен. Подготавливаю установку…")
                    installUpdate(apk)
                }
            } catch (e: Exception) {
                runOnUiThread { note("Ошибка обновления: ${e.message ?: "неизвестная ошибка"}") }
            }
        }.start()
    }

    private fun openUnknownSourcesSettings(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return true

        val appSpecific = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:$packageName")
        )
        return try {
            startActivity(appSpecific)
            true
        } catch (_: Exception) {
            try {
                // Some vendor Android settings apps ignore the package-specific URI.
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
                true
            } catch (_: Exception) {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName")
                        )
                    )
                    note("Открыл сведения о приложении. Если переключателя нет, найди «Установка неизвестных приложений» в настройках Android.")
                    true
                } catch (e: Exception) {
                    note("Не удалось открыть настройки установки APK: ${e.message ?: "экран недоступен"}")
                    false
                }
            }
        }
    }

    private fun installUpdate(apk: File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                note("Открой разрешение «Установка неизвестных приложений» для MikuSO2Vision, включи его и повтори проверку.")
                openUnknownSourcesSettings()
                return
            }

            val installer = packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val callback = Intent(this, MainActivity::class.java).apply {
                    action = "com.venice.s2vision.UPDATE_RESULT"
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getActivity(this, sessionId, callback, flags)
                session.commit(pending.intentSender)
            }
            note("Обновление передано Android Installer. Подтверди установку в системном окне.")
        } catch (e: Exception) {
            note("Не удалось запустить установку: ${e.message ?: "ошибка"}")
        }
    }

    private fun stop() {
        stopService(Intent(this, OverlayService::class.java))
        note("ESP остановлен")
    }

    private fun statusRow(parent: LinearLayout, title: String): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 8)
        }
        row.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val value = TextView(this).apply {
            text = "нет"
            setTextColor(BAD)
            textSize = 15f
        }
        row.addView(value)
        parent.addView(row)
        return value
    }

    private fun button(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 8, 0, 8) }
        }

    private fun space(dp: Int): TextView = TextView(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, (dp * resources.displayMetrics.density).toInt())
    }

    private fun note(s: String) {
        log.text = s
    }
}
