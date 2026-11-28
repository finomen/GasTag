package net.finomen.gastag.niimbot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.graphics.createBitmap

object LabelRenderer {
    private const val DPI = 300
    private const val LABEL_WIDTH_MM = 50
    private const val LABEL_HEIGHT_MM = 30
    private const val MAX_WIDTH_PX = 560

    fun render(mixText: String, name: String, date: String): Bitmap {
        val dpm = DPI / 25.4f
        val width = minOf(((LABEL_WIDTH_MM * dpm).toInt() / 8) * 8, MAX_WIDTH_PX)
        val height = (LABEL_HEIGHT_MM * dpm).toInt()
        val contentW = width
        val left = 0f
        val margin = 1.5f * dpm

        val bmp = createBitmap(width, height)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val maxW = contentW - 2 * margin
        val usableH = height - 2 * margin
        val minGap = 1.5f * dpm
        val bottom = listOf(name.trim(), date).filter { it.isNotEmpty() }.joinToString("   ")

        val big = paint(Typeface.create("sans-serif-condensed", Typeface.BOLD))
        val bigShare = if (bottom.isEmpty()) {
            1f
        } else {
            0.70f
        }
        val bigBounds = fitText(big, mixText, maxW, (usableH - minGap) * bigShare, minScaleX = 0.8f)
        val small = paint(Typeface.create("sans-serif-condensed", Typeface.NORMAL))
        val smallMaxH = minOf(usableH - minGap - bigBounds.height(), usableH * 0.30f, bigBounds.height() * 0.5f)
        val smallBounds = if (bottom.isEmpty()) {
            Rect()
        } else {
            fitText(small, bottom, maxW, smallMaxH, minScaleX = 0.85f)
        }

        val blocks = if (bottom.isEmpty()) {
            1
        } else {
            2
        }
        val gap = (usableH - bigBounds.height() - smallBounds.height()) / (blocks + 1)
        val cx = left + contentW / 2f
        var top = margin + gap
        drawAt(canvas, mixText, big, bigBounds, cx, top)
        if (bottom.isNotEmpty()) {
            top += bigBounds.height() + gap
            drawAt(canvas, bottom, small, smallBounds, cx, top)
        }
        return bmp
    }

    private fun paint(tf: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        typeface = tf
        textAlign = Paint.Align.LEFT
    }

    private fun fitText(p: Paint, text: String, maxW: Float, maxH: Float, minScaleX: Float = 1f): Rect {
        val r = Rect()
        p.textScaleX = 1f
        p.textSize = 200f
        p.getTextBounds(text, 0, text.length, r)
        val byW = maxW / r.width().coerceAtLeast(1)
        val byH = maxH / r.height().coerceAtLeast(1)
        if (byH > byW) {
            val scaleX = maxOf(minScaleX, byW / byH)
            p.textScaleX = scaleX
            p.textSize = 200f * minOf(byH, byW / scaleX)
        } else {
            p.textSize = 200f * byH
        }
        p.getTextBounds(text, 0, text.length, r)
        if (r.width() > maxW || r.height() > maxH) {
            p.textSize *= minOf(maxW / r.width(), maxH / r.height())
            p.getTextBounds(text, 0, text.length, r)
        }
        return r
    }

    private fun drawAt(c: Canvas, text: String, p: Paint, bounds: Rect, cx: Float, top: Float) {
        c.drawText(text, cx - bounds.exactCenterX(), top - bounds.top, p)
    }
}
