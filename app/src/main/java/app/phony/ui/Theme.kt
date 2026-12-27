package app.phony.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import app.phony.data.Repo
import app.phony.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.absoluteValue

/** The colors that change between the dark and the light look. */
class Look(val light: Boolean, val ground: Color, val panel: Color, val lit: Color, val field: Color, val soft: Color, val sub: Color, val quiet: Color, val missed: Color, /** Words and icons. */ val on: Color, /** Words on a button that has the color of words. */ val over: Color) {
    companion object {
        val DARK = Look(false, Color(0xFF1C2758), Color(0xFF2A3870), Color(0xFF3D4F99), Color(0xFF33427F), Color(0xFFD3DAF7), Color(0xFFC9D2F5), Color(0xFFA9B5E6), Color(0xFFFFB3A8), Color.White, Color(0xFF18224F))
        val LIGHT = Look(true, Color(0xFFF4F6FD), Color(0xFFE2E8FB), Color(0xFFC6D2F7), Color(0xFFD8E0F8), Color(0xFF414D82), Color(0xFF4A5589), Color(0xFF5D699E), Color(0xFFB3261E), Color(0xFF18224F), Color.White)
        val NAMES = listOf("Dark", "Light", "Same as phone")
        /** Which of [NAMES] was chosen. */
        var choice by mutableIntStateOf(0)
        fun load() { choice = Repo.prefs.getInt("look", 0).coerceIn(NAMES.indices) }
        fun choose(i: Int) { choice = i; Repo.prefs.edit().putInt("look", i).apply() }
    }
}
/** Calls are always dark, so dark is what there is until a screen asks for the chosen look. */
val LocalLook = staticCompositionLocalOf { Look.DARK }

@Composable
fun Looked(content: @Composable () -> Unit) {
    val light = Look.choice == 1 || Look.choice == 2 && !isSystemInDarkTheme()
    val v = LocalView.current
    // The navigation buttons sit on Phony, and need to show up there. The status bar stays over the dimmed screen behind it.
    SideEffect { (v.context as? android.app.Activity)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, v).isAppearanceLightNavigationBars = light } }
    CompositionLocalProvider(LocalLook provides if (light) Look.LIGHT else Look.DARK, content = content)
}

/** A circle's color, made dark enough for words when the background is light. */
@Composable @ReadOnlyComposable
fun Color.words() = if (LocalLook.current.light) androidx.compose.ui.graphics.lerp(this, Color(0xFF101A3C), .55f) else this

/** The star of a favorite. */
@Composable @ReadOnlyComposable
fun star() = if (LocalLook.current.light) Color(0xFFE09A00) else C.msg

object C {
    val on: Color @Composable @ReadOnlyComposable get() = LocalLook.current.on
    val over: Color @Composable @ReadOnlyComposable get() = LocalLook.current.over
    val night = Color(0xFF1C2758)
    val nobody = Color(0xFFA9B5E6)
    val ground: Color @Composable @ReadOnlyComposable get() = LocalLook.current.ground
    val panel: Color @Composable @ReadOnlyComposable get() = LocalLook.current.panel
    val lit: Color @Composable @ReadOnlyComposable get() = LocalLook.current.lit
    val field: Color @Composable @ReadOnlyComposable get() = LocalLook.current.field
    val ink = Color(0xFF18224F)
    val soft: Color @Composable @ReadOnlyComposable get() = LocalLook.current.soft
    val sub: Color @Composable @ReadOnlyComposable get() = LocalLook.current.sub
    val quiet: Color @Composable @ReadOnlyComposable get() = LocalLook.current.quiet
    val phone = Color(0xFF8DBBFF)
    val wa = Color(0xFF5BD49A)
    val msg = Color(0xFFFFC95C)
    val loud = Color(0xFFBBAAFF)
    val video = Color(0xFF63DDE3)
    val mail = Color(0xFFFFA9CB)
    val voice = Color(0xFFA9E36B)
    val telegram = Color(0xFF7FCBF5)
    val signal = Color(0xFFA9B8FF)
    val maps = Color(0xFFFFB07C)
    val calendar = Color(0xFFE3D3B4)
    val end = Color(0xFFFF8A7A)
    val onEnd = Color(0xFF3A0F0A)
    val missed: Color @Composable @ReadOnlyComposable get() = LocalLook.current.missed
    val option = Color(0xFFE6EBFB)
    val optionSub = Color(0xFF46528A)
    val danger = Color(0xFFB3261E)
    val white = Color.White
    private val faces = listOf(0xFFF6C177, 0xFFA9C7E8, 0xFFF2B8A0, 0xFFBFD8C2, 0xFFF4D58A, 0xFFD9C3EA, 0xFFBFE0DC, 0xFFF1C6CF, 0xFFC7D3F2, 0xFFF3B79B, 0xFFA8D5D0, 0xFFC9DDAE, 0xFFEBD2A4).map { Color(it) }
    fun face(key: String) = faces[(key.hashCode() % faces.size).absoluteValue]
}

@OptIn(ExperimentalTextApi::class)
val Rubik = FontFamily(listOf(400, 500, 600, 700).map { w ->
    Font(R.font.rubik, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
})

@Composable
fun T(
    text: String, size: Int, modifier: Modifier = Modifier, weight: Int = 400, color: Color = C.on, lines: Int = 1,
    align: TextAlign = TextAlign.Start, lineHeight: TextUnit = TextUnit.Unspecified, underline: Boolean = false,
    /** How far Android's text size may enlarge it, for words inside a button of a fixed size. */ most: Float = 9f,
) = BasicText(
    text, modifier,
    TextStyle(
        color = color, fontSize = LocalDensity.current.fontScale.let { if (it > most) (size * most / it).sp else size.sp }, fontWeight = FontWeight(weight), fontFamily = Rubik, textAlign = align, lineHeight = lineHeight,
        letterSpacing = if (size >= 24) (-0.02).em else TextUnit.Unspecified, textDecoration = if (underline) TextDecoration.Underline else null,
    ),
    overflow = TextOverflow.Ellipsis, maxLines = lines, softWrap = lines > 1,
)

/** Room for larger text: rows get taller along with it. */
@Composable @ReadOnlyComposable
fun grown(h: Int): Dp = (h * (1 + (LocalDensity.current.fontScale - 1).coerceIn(0f, 1f) * .55f)).dp
/** Whether text is so large that names need a second line. */
val largeText @Composable @ReadOnlyComposable get() = LocalDensity.current.fontScale > 1.2f

/** A 24 x 24 line icon. [fill] holds the solid parts. */
private fun icon(line: String, fill: String? = null, width: Float = 2f) = ImageVector.Builder("i", 24.dp, 24.dp, 24f, 24f).apply {
    addPath(addPathNodes(line), stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
    fill?.let { addPath(addPathNodes(it), fill = SolidColor(Color.Black), stroke = SolidColor(Color.Black), strokeLineWidth = 0.6f, strokeLineJoin = StrokeJoin.Round) }
}.build()

object I {
    private const val STAR = "M12 3 L14.7 8.8 L21 9.6 L16.4 14 L17.6 20.3 L12 17.2 L6.4 20.3 L7.6 14 L3 9.6 L9.3 8.8Z"
    val phone = icon("M6.5 3.5 L9.3 3.2 L10.9 7.4 L8.9 9 C9.9 11.4 12.4 14 14.9 15.1 L16.6 13.1 L20.8 14.8 L20.4 17.8 C20.2 19.4 18.9 20.5 17.3 20.4 C10.1 19.7 4.3 13.9 3.6 6.8 C3.5 5.1 4.8 3.7 6.5 3.5Z")
    /** WhatsApp doesn't want its own mark copied, so the Google Play version has a plain bubble. */
    val wa = if (app.phony.BuildConfig.PLAY) icon("M3.5 20.5 L4.8 16.3 A9 9 0 1 1 8 19.4Z M8.2 12 h0.01 M12 12 h0.01 M15.8 12 h0.01", width = 2.2f) else icon("M3.5 20.5 L4.8 16.3 A9 9 0 1 1 8 19.4Z", "M8.9 7.7 L10.3 7.6 L11.1 9.6 L10.2 10.5 C10.8 11.8 12 13 13.4 13.6 L14.4 12.6 L16.4 13.5 L16.2 14.9 C16 15.7 15.3 16.1 14.6 16 C11.2 15.5 8.5 12.8 7.9 9.3 C7.8 8.5 8.2 7.9 8.9 7.7Z")
    val msg = icon("M5.5 4 H18.5 A2.5 2.5 0 0 1 21 6.5 V14 A2.5 2.5 0 0 1 18.5 16.5 H11.5 L6.5 20.5 V16.5 H5.5 A2.5 2.5 0 0 1 3 14 V6.5 A2.5 2.5 0 0 1 5.5 4Z M7.5 8.5 H16.5 M7.5 12 H13")
    val video = icon("M5 6.5 H13.5 A2 2 0 0 1 15.5 8.5 V15.5 A2 2 0 0 1 13.5 17.5 H5 A2 2 0 0 1 3 15.5 V8.5 A2 2 0 0 1 5 6.5Z M15.5 11 L21 7.5 V16.5 L15.5 13")
    val mail = icon("M5 5 H19 A2 2 0 0 1 21 7 V17 A2 2 0 0 1 19 19 H5 A2 2 0 0 1 3 17 V7 A2 2 0 0 1 5 5Z M3.5 7.5 L12 13.5 L20.5 7.5")
    val voice = icon("M5.5 4.5 L8.2 4.2 L9.7 8.2 L7.8 9.7 C8.8 12 11.2 14.5 13.6 15.5 L15.2 13.6 L19.2 15.2 L18.8 18 C18.6 19.5 17.4 20.5 15.9 20.4 C9 19.7 3.5 14.2 2.8 7.6 C2.7 6 3.9 4.7 5.5 4.5Z M13 8 A3.6 3.6 0 0 1 16 11 M13.5 4 A7.6 7.6 0 0 1 20 10.5")
    val telegram = icon("M21 4 L3 11.2 L9 13.6 L11.4 20 L21 4Z M9 13.6 L14.5 9.5")
    val signal = icon("M12 4 A8 8 0 1 1 7.6 18.7 L4 20 L5.2 16.3 A8 8 0 0 1 12 4Z M8.5 12 h0.01 M12 12 h0.01 M15.5 12 h0.01")
    val maps = icon("M12 21 C8 16.5 5.5 13 5.5 9.8 A6.5 6.5 0 0 1 18.5 9.8 C18.5 13 16 16.5 12 21Z M9.8 9.8 A2.2 2.2 0 1 1 14.2 9.8 A2.2 2.2 0 1 1 9.8 9.8Z")
    val calendar = icon("M5 6 H19 V20 H5Z M5 10.5 H19 M8.5 3.5 V7 M15.5 3.5 V7")
    val grip = icon("M5 9 H19 M5 15 H19")
    val search = icon("M4 10.5 A6.5 6.5 0 1 1 17 10.5 A6.5 6.5 0 1 1 4 10.5Z M15.5 15.5 L21 21")
    val add = icon("M12 5 V19 M5 12 H19")
    val back = icon("M15 5 L8 12 L15 19", width = 2.2f)
    val close = icon("M6 6 L18 18 M18 6 L6 18")
    val keypad = icon("M5.5 5 h0.01 M12 5 h0.01 M18.5 5 h0.01 M5.5 12 h0.01 M12 12 h0.01 M18.5 12 h0.01 M5.5 19 h0.01 M12 19 h0.01 M18.5 19 h0.01", width = 3.6f)
    val star = icon(STAR, width = 1.8f)
    val starOn = icon(STAR, STAR, 1.8f)
    val edit = icon("M4 20 L5 15.5 L16 4.5 L19.5 8 L8.5 19Z M13.5 7 L17 10.5")
    val del = icon("M8 5 H21 V19 H8 L2 12Z M11.5 9.5 L16.5 14.5 M16.5 9.5 L11.5 14.5")
    val mute = icon("M9 6 A3 3 0 0 1 15 6 V11 A3 3 0 0 1 9 11Z M5.5 11 A6.5 6.5 0 0 0 18.5 11 M12 17.5 V21 M4 3 L20 20")
    val speaker = icon("M4 9.5 V14.5 H7.5 L12.5 19 V5 L7.5 9.5Z M16 9 A4.5 4.5 0 0 1 16 15 M18.5 6 A8.5 8.5 0 0 1 18.5 18")
    val pause = icon("M8.5 5 V19 M15.5 5 V19")
    val swap = icon("M7 4 L3 8 L7 12 M3 8 H17 M17 12 L21 16 L17 20 M21 16 H7")
    val merge = icon("M12 21 V13 L5 5 M12 13 L19 5")
    val check = icon("M5 12.5 L10 17.5 L19 7")
    val camera = icon("M4 7.5 H8 L9.5 5 H14.5 L16 7.5 H20 V19 H4Z M8.5 13 A3.5 3.5 0 1 1 15.5 13 A3.5 3.5 0 1 1 8.5 13Z")
    val down = icon("M6 9 L12 15 L18 9")
    val more = icon("M12 5 h0.01 M12 12 h0.01 M12 19 h0.01", width = 3.2f)
}

@Composable
fun Ic(v: ImageVector, size: Int, tint: Color = C.on, label: String? = null) =
    Image(rememberVectorPainter(v), label, Modifier.size(size.dp), colorFilter = ColorFilter.tint(tint))

private val photos = object : LruCache<String, ImageBitmap>(24 * 1024) { override fun sizeOf(k: String, b: ImageBitmap) = b.width * b.height / 256 + 1 }

/** Round face: the contact's photo, or initials on a stable color. */
@Composable
fun Face(name: String, photo: String?, size: Dp, modifier: Modifier = Modifier, unknown: Boolean = false, big: String? = null) {
    val img = rememberPhoto(if (size > 100.dp) big ?: photo else photo)
    Box(modifier.size(size).clip(CircleShape).background(if (unknown) C.nobody else C.face(name)), Alignment.Center) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: T(if (unknown) "?" else initials(name), (size.value / 3).toInt(), weight = 500, color = Color(0xFF1D2136))
    }
}

/** A contact's picture, once it is read. */
@Composable
fun rememberPhoto(src: String?): ImageBitmap? {
    val c = LocalContext.current
    // Starts over for each picture, so one person's face never shows for another.
    return key(src) { produceState(src?.let { photos.get(it) }) {
        if (value == null) value = src?.let {
            withContext(Dispatchers.IO) {
                runCatching { c.contentResolver.openInputStream(Uri.parse(it))?.use(BitmapFactory::decodeStream)?.asImageBitmap() }.getOrNull()
            }?.also { b -> photos.put(it, b) }
        }
    }.value }
}

fun forgetPhotos() = photos.evictAll()

fun initials(name: String): String =
    name.split(' ').filter { it.firstOrNull()?.isLetterOrDigit() == true }.let { w -> w.filter { it.first().isLetter() }.ifEmpty { w } }.let { w ->
        if (w.isEmpty()) name.take(1) else listOfNotNull(w.first(), w.drop(1).lastOrNull()).joinToString("") { String(Character.toChars(it.codePointAt(0))) }
    }.uppercase()
