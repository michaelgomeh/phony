package app.phony.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.core.content.res.ResourcesCompat
import app.phony.R
import app.phony.data.Person
import app.phony.data.Repo

/** The same face as in the app, for notifications and home screen icons. */
fun faceBitmap(p: Person, s: Int = 192, round: Boolean = true, text: Float = s / 3f): Bitmap {
    val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888); val c = Canvas(out); val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    fun fill() = if (round) c.drawCircle(s / 2f, s / 2f, s / 2f, paint) else c.drawPaint(paint)
    val photo = p.contact?.let { if (s > 200) it.bigPhoto ?: it.photo else it.photo }?.let { u -> runCatching { Repo.app.contentResolver.openInputStream(Uri.parse(u))?.use(BitmapFactory::decodeStream) }.getOrNull() }
    if (photo != null) {
        val k = s / minOf(photo.width, photo.height).toFloat()
        paint.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate((s - photo.width * k) / 2, (s - photo.height * k) / 2) }) }
        fill()
    } else {
        paint.color = (if (p.contact == null) C.nobody else C.face(p.name)).toArgb(); fill()
        paint.color = 0xFF1D2136.toInt(); paint.textSize = text; paint.textAlign = Paint.Align.CENTER
        runCatching { paint.typeface = ResourcesCompat.getFont(Repo.app, R.font.rubik) }
        c.drawText(if (p.contact == null) "?" else initials(p.name), s / 2f, s / 2f - (paint.ascent() + paint.descent()) / 2, paint)
    }
    return out
}

/** A face that fills the icon, with the action's circle in the corner. Launchers cut the outer sixth away. */
fun shortcutBitmap(p: Person, a: Act): Bitmap {
    val s = 432; val out = faceBitmap(p, s, false, 100f); val c = Canvas(out); val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val at = s / 2f + 66; val x = s / 2f - 66 // Bottom left: launchers put the app's own icon at the bottom right.
    paint.color = C.night.toArgb(); c.drawCircle(x, at, 48f, paint); paint.color = a.color.toArgb(); c.drawCircle(x, at, 42f, paint)
    val k = 46f / 24
    c.save(); c.translate(x - 23f, at - 23f); c.scale(k, k); paint.color = C.ink.toArgb()
    for (n in a.icon.root) if (n is VectorPath) {
        val path: Path = PathParser().addPathNodes(n.pathData).toPath().asAndroidPath()
        if (n.fill != null) { paint.style = Paint.Style.FILL; c.drawPath(path, paint) }
        paint.style = Paint.Style.STROKE; paint.strokeWidth = n.strokeLineWidth; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND; c.drawPath(path, paint)
    }
    c.restore()
    return out
}
