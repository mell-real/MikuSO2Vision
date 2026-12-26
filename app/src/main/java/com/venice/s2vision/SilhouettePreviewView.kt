package com.venice.s2vision

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Decorative, synthetic silhouette preview for the settings screen.
 * It does not inspect the captured screen or feed data into Vision.
 */
class SilhouettePreviewView(context: Context) : View(context) {

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(48, 255, 255, 255)
    }
    private val figurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 11f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(55, 255, 53, 77)
    }

    private var borderColor = 0xFFFF354D.toInt()
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startBorderAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun startBorderAnimation() {
        animator?.cancel()
        animator = ValueAnimator.ofArgb(0xFFFF354D.toInt(), Color.WHITE).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = LinearInterpolator()
            addUpdateListener {
                borderColor = it.animatedValue as Int
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val card = RectF(5f, 5f, width - 5f, height - 5f)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF111116.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(card, 18f, 18f, bg)
        borderPaint.color = borderColor
        canvas.drawRoundRect(card, 18f, 18f, borderPaint)

        // A generic mannequin-like diagram, drawn locally for UI demonstration only.
        val cx = width / 2f
        val top = 22f
        val scale = minOf(1f, (height - 42f) / 150f, (width - 50f) / 100f)
        canvas.save()
        canvas.translate(cx, top)
        canvas.scale(scale, scale)

        val head = RectF(-17f, 0f, 17f, 34f)
        canvas.drawOval(head, fillPaint)
        canvas.drawOval(head, figurePaint)

        val body = Path().apply {
            moveTo(-12f, 42f)
            lineTo(-31f, 54f)
            lineTo(-39f, 91f)
            lineTo(-27f, 96f)
            lineTo(-17f, 68f)
            lineTo(-17f, 108f)
            lineTo(17f, 108f)
            lineTo(17f, 68f)
            lineTo(27f, 96f)
            lineTo(39f, 91f)
            lineTo(31f, 54f)
            lineTo(12f, 42f)
            close()
        }
        canvas.drawPath(body, fillPaint)
        canvas.drawPath(body, glowPaint)
        canvas.drawPath(body, figurePaint)

        val legs = Path().apply {
            moveTo(-10f, 108f)
            lineTo(-14f, 151f)
            moveTo(10f, 108f)
            lineTo(14f, 151f)
        }
        canvas.drawPath(legs, glowPaint)
        canvas.drawPath(legs, figurePaint)

        // The animated frame encloses the complete synthetic figure.
        borderPaint.color = borderColor
        borderPaint.strokeWidth = 3f
        canvas.drawRoundRect(RectF(-52f, -8f, 52f, 160f), 12f, 12f, borderPaint)
        canvas.restore()
    }
}
