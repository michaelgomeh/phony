package app.phony.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.io.File
import kotlin.math.max

/** The person's own picture behind the lists and the keypad, darkened just enough to keep names readable. */
object Backdrop {
    class Pic(val image: ImageBitmap, val shade: Float, /** The same for the light look. */ val veil: Float)
    var pic by mutableStateOf<Pic?>(null)
    private fun file(c: Context) = File(c.filesDir, "background.jpg")

    fun load(c: Context) { if (pic == null) pic = file(c).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.let(::make) }
    fun set(c: Context, b: Bitmap) {
        val k = 2000f / max(b.width, b.height)
        val s = if (k < 1) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
        val tmp = File(c.filesDir, "background.tmp")
        tmp.outputStream().use { check(s.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        check(tmp.renameTo(file(c)))
        pic = make(s)
    }
    fun clear(c: Context) { file(c).delete(); pic = null }
    fun make(b: Bitmap) = Pic(b.asImageBitmap(), shade(b), veil(b))

    /** Light pictures need more shade than dark ones. Judged by the brighter parts, where white names would get lost. */
    fun shade(b: Bitmap) = cover(tones(b)[518])
    /** The other way around: dark names get lost in the darker parts. */
    fun veil(b: Bitmap) = cover(1 - tones(b)[57])
    private fun cover(worst: Float) = (1 - .28f / worst.coerceAtLeast(.01f)).coerceIn(.35f, .74f)
    private fun tones(b: Bitmap): List<Float> {
        val s = Bitmap.createScaledBitmap(b, 24, 24, true); val px = IntArray(576).also { s.getPixels(it, 0, 24, 0, 0, 24, 24) }
        return px.map { ((it shr 16 and 255) * .3f + (it shr 8 and 255) * .59f + (it and 255) * .11f) / 255 }.sorted()
    }
}

@Composable
fun Backed(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().background(C.ground)) {
    Backdrop.pic?.let { Image(it.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop); Box(Modifier.fillMaxSize().background(C.ground.copy(alpha = if (LocalLook.current.light) it.veil else it.shade))) }
    content()
}
