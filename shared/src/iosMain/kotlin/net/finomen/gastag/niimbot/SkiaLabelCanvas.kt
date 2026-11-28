package net.finomen.gastag.niimbot

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWeight
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.jetbrains.skia.Typeface

internal actual fun createLabelCanvas(width: Int, height: Int): LabelCanvas = SkiaLabelCanvas(width, height)

private class SkiaPen(typeface: Typeface?) : LabelPen {
    val font = Font(typeface, 200f)

    override var textSize: Float
        get() = font.size
        set(value) {
            font.size = value
        }
    override var textScaleX: Float
        get() = font.scaleX
        set(value) {
            font.scaleX = value
        }

    override fun bounds(text: String): TextBounds {
        val r = font.measureText(text)
        return TextBounds(r.left, r.top, r.right, r.bottom)
    }
}

private class SkiaLabelCanvas(private val width: Int, private val height: Int) : LabelCanvas {
    private val surface = Surface.makeRasterN32Premul(width, height)
    private val paint = Paint().apply {
        color = Color.BLACK
        isAntiAlias = true
    }

    init {
        surface.canvas.clear(Color.WHITE)
    }

    override fun pen(bold: Boolean): LabelPen {
        val weight = if (bold) {
            FontWeight.BOLD
        } else {
            FontWeight.NORMAL
        }
        val style = FontStyle(weight, FontWidth.CONDENSED, FontSlant.UPRIGHT)
        val typeface = FontMgr.default.matchFamilyStyle(FAMILY, style)
            ?: FontMgr.default.matchFamilyStyle(null, style)
        return SkiaPen(typeface)
    }

    override fun drawText(text: String, pen: LabelPen, x: Float, baseline: Float) {
        surface.canvas.drawString(text, x, baseline, (pen as SkiaPen).font, paint)
    }

    override fun toImage(): LabelImage {
        val bitmap = Bitmap.makeFromImage(surface.makeImageSnapshot())
        val px = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                px[y * width + x] = bitmap.getColor(x, y)
            }
        }
        return LabelImage(width, height, px)
    }

    companion object {
        private const val FAMILY = "Helvetica Neue"
    }
}
