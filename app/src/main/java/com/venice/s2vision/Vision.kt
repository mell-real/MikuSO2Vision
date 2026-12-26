package com.venice.s2vision

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max

object Vision {

    data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

    fun detect(
        bmp: Bitmap,
        minArea: Double,
        useRgb: Boolean,
        rMin: Int, rMax: Int,
        gMin: Int, gMax: Int,
        bMin: Int, bMax: Int,
        hMin: Int, hMax: Int,
        sMin: Int, vMin: Int,
        maskOut: Bitmap? = null
    ): List<Box> {
        val src = Mat()
        Utils.bitmapToMat(bmp, src)

        val mask = Mat()
        if (useRgb) {
            val rgb = Mat()
            Imgproc.cvtColor(src, rgb, Imgproc.COLOR_RGBA2RGB)
            Core.inRange(
                rgb,
                Scalar(rMin.toDouble(), gMin.toDouble(), bMin.toDouble()),
                Scalar(rMax.toDouble(), gMax.toDouble(), bMax.toDouble()),
                mask
            )
            rgb.release()
        } else {
            val hsv = Mat()
            Imgproc.cvtColor(src, hsv, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(hsv, hsv, Imgproc.COLOR_RGB2HSV)
            Core.inRange(
                hsv,
                Scalar(hMin.toDouble(), sMin.toDouble(), vMin.toDouble()),
                Scalar(hMax.toDouble(), 255.0, 255.0),
                mask
            )
            hsv.release()
        }

        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, kernel)
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN, kernel)

        if (maskOut != null) {
            val rgba = Mat()
            Imgproc.cvtColor(mask, rgba, Imgproc.COLOR_GRAY2RGBA)
            Utils.matToBitmap(rgba, maskOut)
            rgba.release()
        }

        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)

        val out = ArrayList<Box>()
        val maxArea = bmp.width * bmp.height * 0.25
        for (c in contours) {
            val area = Imgproc.contourArea(c)
            if (area < minArea || area > maxArea) continue
            val r: Rect = Imgproc.boundingRect(c)
            val aspect = r.width.toFloat() / max(1, r.height)
            if (aspect < 0.15f || aspect > 4.0f) continue
            out.add(Box(r.x, r.y, r.width, r.height))
        }

        src.release()
        mask.release()
        hierarchy.release()
        contours.forEach { it.release() }
        return out
    }
}
