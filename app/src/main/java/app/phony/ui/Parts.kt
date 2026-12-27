package app.phony.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import app.phony.BuildConfig
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun Modifier.tap(label: String? = null, enabled: Boolean = true, onClick: () -> Unit) =
    (if (label != null) semantics { contentDescription = label } else this).clickable(enabled = enabled, role = Role.Button, onClick = onClick)

@Composable
fun Glyph(v: ImageVector, label: String, size: Int = 26, tint: Color = C.on, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).tap(label, onClick = onClick), Alignment.Center) { Ic(v, size, tint) }

@Composable
fun Big(text: String, modifier: Modifier = Modifier, bg: Color = C.on, fg: Color = C.over, enabled: Boolean = true, onClick: () -> Unit) =
    Box(modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(if (enabled) bg else bg.copy(alpha = .4f)).tap(enabled = enabled, onClick = onClick), Alignment.Center) {
        T(text, 18, weight = 600, color = fg, most = 1.4f)
    }

@Composable
fun Small(text: String, bg: Color = C.on, fg: Color = C.over, enabled: Boolean = true, onClick: () -> Unit) =
    Box(Modifier.height(44.dp).clip(CircleShape).background(if (enabled) bg else bg.copy(alpha = .4f)).tap(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp), Alignment.Center) {
        T(text, 17, weight = 600, color = fg, most = 1.25f)
    }

@Composable
fun Head(title: String, onClose: () -> Unit, right: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(I.close, "Close", onClick = onClose)
        Spacer(Modifier.width(4.dp))
        T(title, 24, Modifier.weight(1f), 600, most = 1.3f)
        right()
    }

/** Ways to reach someone, side by side: Call, WhatsApp and Message unless told otherwise. */
@Composable
fun ActionRow(modifier: Modifier = Modifier, acts: List<Act> = Act.MAIN, height: Int = 92, onAct: (Act) -> Unit) = Row(modifier, Arrangement.spacedBy(10.dp)) {
    acts.forEach { a ->
        Column(
            Modifier.weight(1f).height(height.dp).clip(RoundedCornerShape(26.dp)).background(a.color).tap { onAct(a) },
            Arrangement.spacedBy(if (height < 80) 4.dp else 7.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) { Ic(a.icon, if (height < 80) 24 else 30, C.ink); T(a.button, 15, weight = 600, color = C.ink, most = if (acts.size > 3) 1f else 1.15f) }
    }
}

/** What a person can be dragged onto, from top to bottom. */
enum class Act(val color: Color, val icon: ImageVector, val label: String, val verb: String, val button: String, val about: String) {
    Phone(C.phone, I.phone, "Phone", "Call", "Call", "Phone call"),
    Speaker(C.loud, I.speaker, "Speaker", "Speaker call", "Speaker", "Phone call on speaker"),
    WhatsApp(C.wa, I.wa, "WhatsApp", if (BuildConfig.PLAY) "Chat with" else "WhatsApp", "WhatsApp", "Opens the chat"),
    Voice(C.voice, I.voice, if (BuildConfig.PLAY) "Voice" else "WA call", if (BuildConfig.PLAY) "Voice call" else "WhatsApp call", if (BuildConfig.PLAY) "Voice" else "WA call", "WhatsApp voice call"),
    Video(C.video, I.video, if (BuildConfig.PLAY) "Video" else "WA video", "Video call", if (BuildConfig.PLAY) "Video" else "WA video", "WhatsApp video call"),
    Message(C.msg, I.msg, "Messages", "Message", "Message", "Text message"),
    Email(C.mail, I.mail, "Email", "Email", "Email", "New email"),
    Telegram(C.telegram, I.telegram, "Telegram", "Telegram", "Telegram", "Opens the chat"),
    Signal(C.signal, I.signal, "Signal", "Signal", "Signal", "Opens the chat"),
    Maps(C.maps, I.maps, "Maps", "Find", "Maps", "Shows their saved address"),
    Calendar(C.calendar, I.calendar, "Calendar", "Meet", "Calendar", "New event with them");

    /** Speaker, voice and video are other ways to use the same app, with the same number. */
    val base get() = when (this) { Speaker -> Phone; Voice, Video -> WhatsApp; else -> this }
    companion object { val MAIN = listOf(Phone, WhatsApp, Message) }
}

@Composable
fun Input(
    value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, hint: String = "", label: String = hint,
    keyboard: KeyboardOptions = KeyboardOptions.Default, icon: ImageVector? = null, round: Int = 16,
) = Row(
    modifier.height(52.dp).clip(RoundedCornerShape(round.dp)).background(C.field).padding(horizontal = 16.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    icon?.let { Ic(it, 22) }
    BasicTextField(
        value, onChange, Modifier.weight(1f).semantics { contentDescription = label }, singleLine = true, keyboardOptions = keyboard,
        textStyle = TextStyle(color = C.on, fontSize = 18.sp, fontFamily = Rubik, fontWeight = FontWeight.Normal), cursorBrush = SolidColor(C.on),
        decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (value.isEmpty()) T(hint, 18, color = C.sub); inner() } },
    )
}

/** Panel that slides over the current screen. A tap outside closes it. */
@Composable
fun Sheet(onClose: () -> Unit, bg: Color = C.white, content: @Composable ColumnScope.() -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onClose)
    // The panel is light in every look, so the navigation buttons on it are dark.
    val v = LocalView.current
    DisposableEffect(v) {
        val bars = (v.context as? android.app.Activity)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, v) }
        val was = bars?.isAppearanceLightNavigationBars; bars?.isAppearanceLightNavigationBars = true
        onDispose { if (was != null) bars.isAppearanceLightNavigationBars = was }
    }
    val up = remember { Animatable(0f) }
    LaunchedEffect(Unit) { up.animateTo(1f, tween(220, easing = FastOutSlowInEasing)) }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color(0xFF0E1638), alpha = .72f * up.value) }.pointerInput(Unit) { detectTapGestures { onClose() } }, Alignment.BottomCenter) {
        Column(
            Modifier.graphicsLayer { translationY = (1 - up.value) * size.height }
                .fillMaxWidth().clip(RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)).background(bg).pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 30.dp, bottom = 16.dp),
            Arrangement.spacedBy(10.dp), content = content,
        )
    }
}

/** Lets a list fade out where it goes on, instead of being cut off. */
fun Modifier.fades(s: ScrollableState, below: Boolean = true) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val h = 20.dp.toPx()
    if (s.canScrollBackward) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, h), blendMode = BlendMode.DstIn, size = Size(size.width, h))
    if (below && s.canScrollForward) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - h, size.height), Offset(0f, size.height - h), Size(size.width, h), blendMode = BlendMode.DstIn)
}

@Composable
fun SheetTitle(t: String) = T(t, 27, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), 600, C.ink, lines = 3, lineHeight = 31.sp)

@Composable
fun Option(title: String, sub: String? = null, left: @Composable () -> Unit = {}, right: @Composable () -> Unit = {}, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).background(C.option).tap(onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    left()
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        T(title, 18, weight = 600, color = C.ink, lines = 2)
        sub?.let { T(it, 15, color = C.optionSub, lines = 4) }
    }
    right()
}

@Composable
fun SheetCancel(text: String = "Cancel", underline: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().height(48.dp).clip(CircleShape).tap(onClick = onClick), Alignment.Center) { T(text, 17, weight = 600, color = C.ink, underline = underline) }

@Composable
fun CheckRow(text: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Checkbox) { onChange(!on) }.padding(horizontal = 12.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(C.ink).padding(2.dp), Alignment.Center) {
        if (on) Ic(I.check, 18, C.white) else Box(Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)).background(C.option))
    }
    T(text, 17, weight = 500, color = C.ink, lines = 2)
}

val KEYS = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")

@Composable
fun Pad(modifier: Modifier = Modifier, keyHeight: Int = 72, onLong: (Char) -> Unit = {}, onKey: (Char) -> Unit) = Column(modifier, Arrangement.spacedBy(10.dp)) {
    KEYS.chunked(3).forEach { r ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            r.forEach { (k, l) ->
                Column(
                    Modifier.weight(1f).height(keyHeight.dp).clip(RoundedCornerShape(26.dp)).background(C.panel)
                        .combinedClickable(role = Role.Button, onLongClick = { onLong(k[0]) }) { onKey(k[0]) },
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) { T(k, 30, weight = 500, most = 1.15f); if (l.isNotEmpty()) T(l, 13, color = C.soft, most = 1.15f) }
            }
        }
    }
}
