package net.finomen.gastag.niimbot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.graphics.createBitmap

internal actual fun createLabelCanvas(width: Int, height: Int): LabelCanvas = AndroidLabelCanvas(width, height)

private class AndroidPen(val paint: Paint) : LabelPen {
    override var textSize: Float
        get() = paint.textSize
        set(value) {
            paint.textSize = value
        }
    override var textScaleX: Float
        get() = paint.textScaleX
        set(value) {
            paint.textScaleX = value
        }

    override fun bounds(text: String): TextBounds {
        val r = Rect()
        paint.getTextBounds(text, 0, text.length, r)
        return TextBounds(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
    }
}

private class AndroidLabelCanvas(width: Int, height: Int) : LabelCanvas {
    private val bitmap = createBitmap(width, height)
    private val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE) }

    override fun pen(bold: Boolean): LabelPen {
        val style = if (bold) {
            Typeface.BOLD
        } else {
            Typeface.NORMAL
        }
        return AndroidPen(
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                typeface = Typeface.create("sans-serif-condensed", style)
                textAlign = Paint.Align.LEFT
            }
        )
    }

    override fun drawText(text: String, pen: LabelPen, x: Float, baseline: Float) {
        canvas.drawText(text, x, baseline, (pen as AndroidPen).paint)
    }

    override fun toImage(): LabelImage {
        val px = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return LabelImage(bitmap.width, bitmap.height, px)
    }
}

fun LabelImage.toBitmap(): Bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
