package net.finomen.gastag.niimbot

class LabelImage(val width: Int, val height: Int, val argb: IntArray)

internal class TextBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2f
}

internal interface LabelPen {
    var textSize: Float
    var textScaleX: Float

    fun bounds(text: String): TextBounds
}

internal interface LabelCanvas {
    fun pen(bold: Boolean): LabelPen

    fun drawText(text: String, pen: LabelPen, x: Float, baseline: Float)

    fun toImage(): LabelImage
}

internal expect fun createLabelCanvas(width: Int, height: Int): LabelCanvas

object LabelRenderer {
    private const val DPI = 300
    private const val LABEL_WIDTH_MM = 50
    private const val LABEL_HEIGHT_MM = 30
    private const val MAX_WIDTH_PX = 560

    fun render(mixText: String, name: String, date: String): LabelImage {
        val dpm = DPI / 25.4f
        val width = minOf(((LABEL_WIDTH_MM * dpm).toInt() / 8) * 8, MAX_WIDTH_PX)
        val height = (LABEL_HEIGHT_MM * dpm).toInt()
        val contentW = width
        val left = 0f
        val margin = 1.5f * dpm

        val canvas = createLabelCanvas(width, height)

        val maxW = contentW - 2 * margin
        val usableH = height - 2 * margin
        val minGap = 1.5f * dpm
        val bottom = listOf(name.trim(), date).filter { it.isNotEmpty() }.joinToString("   ")

        val big = canvas.pen(bold = true)
        val bigShare = if (bottom.isEmpty()) {
            1f
        } else {
            0.70f
        }
        val bigBounds = fitText(big, mixText, maxW, (usableH - minGap) * bigShare, minScaleX = 0.8f)
        val small = canvas.pen(bold = false)
        val smallMaxH = minOf(usableH - minGap - bigBounds.height, usableH * 0.30f, bigBounds.height * 0.5f)
        val smallBounds = if (bottom.isEmpty()) {
            TextBounds(0f, 0f, 0f, 0f)
        } else {
            fitText(small, bottom, maxW, smallMaxH, minScaleX = 0.85f)
        }

        val blocks = if (bottom.isEmpty()) {
            1
        } else {
            2
        }
        val gap = (usableH - bigBounds.height - smallBounds.height) / (blocks + 1)
        val cx = left + contentW / 2f
        var top = margin + gap
        canvas.drawText(mixText, big, cx - bigBounds.centerX, top - bigBounds.top)
        if (bottom.isNotEmpty()) {
            top += bigBounds.height + gap
            canvas.drawText(bottom, small, cx - smallBounds.centerX, top - smallBounds.top)
        }
        return canvas.toImage()
    }

    private fun fitText(p: LabelPen, text: String, maxW: Float, maxH: Float, minScaleX: Float = 1f): TextBounds {
        p.textScaleX = 1f
        p.textSize = 200f
        var r = p.bounds(text)
        val byW = maxW / r.width.coerceAtLeast(1f)
        val byH = maxH / r.height.coerceAtLeast(1f)
        if (byH > byW) {
            val scaleX = maxOf(minScaleX, byW / byH)
            p.textScaleX = scaleX
            p.textSize = 200f * minOf(byH, byW / scaleX)
        } else {
            p.textSize = 200f * byH
        }
        r = p.bounds(text)
        if (r.width > maxW || r.height > maxH) {
            p.textSize *= minOf(maxW / r.width, maxH / r.height)
            r = p.bounds(text)
        }
        return r
    }
}
