package net.finomen.gastag.niimbot

import android.graphics.Bitmap
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders sample labels to build/labels as PNG files so the layout can be inspected. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LabelRenderTest {
    @Test
    fun renderSamples() {
        val out = File("build/labels").apply { mkdirs() }
        listOf("21.0/35.0" to "mix", "32.0" to "nitrox").forEach { (text, tag) ->
            val bmp = LabelRenderer.render(text, "Nikolai", "2026-11-25")
            assertEquals(560, bmp.width) // 50 mm label on the 300 dpi head, capped to 560 dots
            assertEquals(354, bmp.height) // 30 mm at 300 dpi
            File(out, "label-$tag.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
