package com.venice.s2vision

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

class EspView(context: Context) : View(context) {

    var imgW = 1
    var imgH = 1
    var thickness = 3f
    var lines = true
    var color = Color.parseColor("#38E0A0")
    var showTestBox = false

    var boxes: List<Pair<Vision.Box, Long>> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = thickness
        color = this@EspView.color
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#8038E0A0")
    }

    private val testPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.RED
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        if (showTestBox) {
            testPaint.color = color
            testPaint.strokeWidth = thickness
            canvas.drawRect(100f, 100f, 400f, 400f, testPaint)
        }

        if (boxes.isEmpty() || imgW <= 1 || imgH <= 1) return

        val sx = width.toFloat() / imgW
        val sy = height.toFloat() / imgH
        paint.strokeWidth = thickness
        paint.color = color
        linePaint.color = Color.argb(128, Color.red(color), Color.green(color), Color.blue(color))

        val cx = width / 2f
        val cy = height / 2f

        for ((b, _) in boxes) {
            val l = b.x * sx
            val t = b.y * sy
            val r = (b.x + b.w) * sx
            val bt = (b.y + b.h) * sy
            canvas.drawRect(l, t, r, bt, paint)
            if (lines) {
                val bx = (l + r) / 2f
                val by = (t + bt) / 2f
                canvas.drawLine(cx, cy, bx, by, linePaint)
            }
        }
    }
}
