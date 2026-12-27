package app.phony.ui

import android.telecom.Call
import android.telecom.CallAudioState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.phony.call.Audio
import app.phony.call.Line
import app.phony.call.Sim
import app.phony.call.title
import app.phony.data.pretty
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

interface CallActs {
    fun answer(id: Int); fun decline(id: Int, text: String? = null); fun end(id: Int); fun hold(id: Int, on: Boolean); fun swap(live: Int?, held: Int); fun merge(id: Int)
    fun mute(on: Boolean); fun route(r: Int); fun tone(id: Int, k: Char); fun toneEnd(id: Int); fun goOn(id: Int, yes: Boolean); fun sim(id: Int, s: Sim, keep: Boolean); fun add(); fun message(l: Line)
}


@Composable
fun CallScreen(lines: List<Line>, audio: Audio, a: CallActs, pad: Boolean = false) {
    val ring = lines.firstOrNull { it.ringing }
    val ask = lines.firstOrNull { it.state == Call.STATE_SELECT_PHONE_ACCOUNT }
    val main = lines.firstOrNull { it.state != Call.STATE_HOLDING && it.state != Call.STATE_DISCONNECTED && !it.ringing } ?: lines.firstOrNull { it.held } ?: lines.firstOrNull()
    val front = ring ?: main
    val photo = rememberPhoto(front?.takeIf { !it.conference }?.person?.contact?.bigPhoto)
    Box(Modifier.fillMaxSize().background(C.ground)) {
        // A contact's photo fills the screen, darker where the words and buttons are.
        if (photo != null) {
            Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to C.ground.copy(alpha = .82f), .26f to C.ground.copy(alpha = .3f), .42f to C.ground.copy(alpha = .12f), .62f to C.ground.copy(alpha = .6f), 1f to C.ground.copy(alpha = .92f))))
        }
        when {
            ring != null -> key(ring.id) { Incoming(ring, main?.takeIf { it.id != ring.id && it.ended == null }, a, photo != null) }
            main != null -> OnCall(main, lines.firstOrNull { it.held && it.id != main.id }, audio, a, pad, photo != null)
        }
        ask?.let { l ->
            var keep by remember { mutableStateOf(false) }
            Sheet({ a.end(l.id) }) {
                SheetTitle("Call with which SIM?")
                l.sims.forEachIndexed { i, s ->
                    Option(s.label, s.detail, left = { Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Act.MAIN[i % 2 * 2].color), Alignment.Center) { T("${i + 1}", 18, weight = 600, color = C.ink) } }) { a.sim(l.id, s, keep) }
                }
                CheckRow("Remember for ${l.person.first}", keep) { keep = it }
                SheetCancel { a.end(l.id) }
            }
        }
        main?.wait?.let { w ->
            Sheet({ a.goOn(main.id, false) }) {
                SheetTitle("Send these tones?"); T(w, 20, Modifier.padding(horizontal = 8.dp), 500, C.ink)
                Big("Send", bg = C.ink, fg = C.white) { a.goOn(main.id, true) }
                SheetCancel { a.goOn(main.id, false) }
            }
        }
    }
}

/** Drag the face to a side, or tap a side. */
@Composable
private fun Incoming(l: Line, other: Line?, a: CallActs, full: Boolean) {
    val scope = rememberCoroutineScope(); val haptic = LocalHapticFeedback.current
    val pos = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var reply by remember { mutableStateOf(false) }
    var side by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        val d = LocalDensity.current
        fun px(v: Int) = with(d) { v.dp.toPx() }
        val wide = maxWidth > maxHeight && maxHeight < 520.dp
        val y = if (wide) h * .56f else h - px(190)
        // Over a full-screen photo, a small handle takes the place of the face.
        val half = if (full) 52 else if (wide) 62 else 86
        val face = Offset(w / 2, if (wide) y else if (full) y - px(150) else h * .36f)
        val inset = if (wide) w * .2f else px(88)
        val left = Offset(inset, y); val right = Offset(w - inset, y)
        val at = face + pos.value
        // Past two fifths of the way to a button counts as a choice.
        fun choose(p: Offset): Int { val dx = p.x - face.x; val dy = p.y - face.y; val far = kotlin.math.hypot(dx, dy) > px(90); return if (!far || kotlin.math.abs(dx) < px(36)) 0 else if (dx < 0) -1 else 1 }
        Column(Modifier.fillMaxWidth().padding(top = if (wide) 8.dp else 32.dp, start = 24.dp, end = 24.dp), Arrangement.spacedBy(if (wide) 2.dp else 8.dp), Alignment.CenterHorizontally) {
            T(if (other != null) "Incoming call, ${other.title} will be put on hold" else listOfNotNull("Incoming call", l.label.ifEmpty { null }, l.sim).joinToString(", "), 18, color = C.soft, lines = if (wide) 1 else 2, align = TextAlign.Center)
            T(l.title, if (wide || l.title.length > 14) 32 else 44, weight = 600, lines = if (wide) 1 else 2, align = TextAlign.Center)
            if (l.person.contact != null && l.person.number != null) T(pretty(l.person.number), 16, color = C.soft)
        }
        Canvas(Modifier.fillMaxSize()) {
            listOf(Triple(left, C.end, -1), Triple(right, C.wa, 1)).forEach { (to, c, s) ->
                val from = if (wide) at + Offset(s * px(half), 0f) else at + Offset(s * px(if (full) 26 else 35), px(if (full) 46 else 70))
                val p = Path().apply { if (wide) { moveTo(from.x, from.y); quadraticTo((from.x + to.x) / 2, (from.y + to.y) / 2 + px(34), to.x - s * px(60), to.y) } else { moveTo(from.x, from.y); quadraticTo(from.x + s * px(66), from.y + (to.y - from.y) * .4f, to.x, to.y - px(60)) } }
                drawPath(p, c, style = if (side == s) Stroke(px(5), cap = StrokeCap.Round) else Stroke(px(5), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1f, px(13)))))
            }
        }
        @Composable fun choice(c: Offset, bg: Color, fg: Color, i: ImageVector, t: String, on: Boolean, f: () -> Unit) {
            val r = if (on) 60 else 52
            Column(Modifier.offset { IntOffset((c.x - px(60)).roundToInt(), (c.y - px(60)).roundToInt()) }.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(120.dp), Alignment.Center) { Box(Modifier.size((r * 2).dp).clip(CircleShape).background(bg).tap(t, onClick = f), Alignment.Center) { Ic(i, 45, fg) } }
                T(t, 18, weight = 600)
            }
        }
        choice(left, C.end, C.onEnd, I.close, "Decline", side == -1) { a.decline(l.id) }
        choice(right, C.wa, C.ink, I.phone, "Answer", side == 1) { a.answer(l.id) }
        Box(Modifier.offset { IntOffset((at.x - px(half)).roundToInt(), (at.y - px(half)).roundToInt()) }.size((half * 2).dp).clip(CircleShape).background(when (side) { -1 -> C.end; 1 -> C.wa; else -> C.white }).padding(6.dp)
            .pointerInput(l.id) {
                detectDragGestures(
                    onDragEnd = { val s = side; side = 0; when (s) { -1 -> a.decline(l.id); 1 -> a.answer(l.id) }; scope.launch { pos.animateTo(Offset.Zero) } },
                    onDragCancel = { side = 0; scope.launch { pos.animateTo(Offset.Zero) } },
                ) { c, move ->
                    c.consume()
                    val next = pos.value + move
                    scope.launch { pos.snapTo(next) }
                    val s = choose(face + next)
                    if (s != side) { side = s; if (s != 0) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                }
            }, Alignment.Center) { if (full) Ic(I.phone, 40, C.ink) else Face(l.person.name, l.person.contact?.photo, (half * 2 - 12).dp, unknown = l.person.contact == null, big = l.person.contact?.bigPhoto) }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            T(if (full) "Drag to a side, or tap a button" else "Drag ${l.person.first} to a side, or tap a button", 16, Modifier.padding(horizontal = 16.dp), color = C.soft, most = 1.2f)
            if (l.person.number != null) Box(Modifier.height(44.dp).tap { reply = true }.padding(horizontal = 16.dp), Alignment.Center) { T("Decline with a message", 16, weight = 500, underline = true, most = 1.4f) }
        }
    }
    if (reply) Sheet({ reply = false }) {
        SheetTitle("Decline and send")
        listOf("I’ll call you back soon.", "Can’t talk now. Is it urgent?", "I’m on my way.").forEach { t -> Option(t) { reply = false; a.decline(l.id, t) } }
        SheetCancel { reply = false }
    }
}

@Composable
private fun OnCall(l: Line, held: Line?, audio: Audio, a: CallActs, startPad: Boolean, full: Boolean) {
    var pad by remember { mutableStateOf(startPad) }
    var typed by remember(l.id) { mutableStateOf("") }
    var routes by remember { mutableStateOf(false) }
    // Wakes once a second, right when the next second starts.
    fun secs() = if (l.since > 0) (System.currentTimeMillis() - l.since) / 1000 else 0
    val now by produceState(secs(), l.id, l.live, l.since) { while (true) { value = secs(); delay(1005 - ((System.currentTimeMillis() - l.since) % 1000 + 1000) % 1000) } }
    val clock = clock(now)
    val via = l.sim?.let { ", $it" }.orEmpty()
    val status = when {
        l.ended != null -> l.ended
        l.held -> "On hold"
        l.state == Call.STATE_DIALING -> "Ringing$via"
        l.state == Call.STATE_DISCONNECTING -> "Ending"
        l.live -> clock
        else -> "Calling$via"
    }
    androidx.activity.compose.BackHandler(pad) { pad = false }
    val scope = rememberCoroutineScope(); var last by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val small = maxHeight < 700.dp
        val wide = maxWidth > maxHeight && maxHeight < 520.dp
        val f = if (small) 96 else if (held != null) 120 else 148
        @Composable fun other() {
            if (held != null) Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp).fillMaxWidth().height(72.dp).clip(CircleShape).background(C.panel).tap("Switch to ${held.title}") { a.swap(l.id, held.id) }.padding(start = 10.dp, end = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Face(held.title, held.person.contact?.photo, 52.dp, unknown = held.person.contact == null && !held.conference); T(held.title, 20, Modifier.weight(1f), 600); T("On hold", 16, color = C.soft)
            }
        }
        @Composable fun who() {
                if (!full) Face(l.title, l.person.contact?.photo, f.dp, unknown = l.person.contact == null && !l.conference, big = l.person.contact?.bigPhoto)
                T(l.title, if (l.title.length > 16) 28 else 38, Modifier.padding(top = 18.dp, start = 24.dp, end = 24.dp), 600, lines = 2, align = TextAlign.Center)
                T(if (l.conference && l.ended == null) "${l.members} people, $status" else status, 20, Modifier.padding(top = 10.dp), color = C.soft)
        }
        @Composable fun keys() {
                T(typed.takeLast(16), 36, Modifier.height(48.dp), 500)
                Pad(Modifier.padding(horizontal = 28.dp, vertical = 16.dp), if (small) 56 else 72) { k -> typed += k; last?.cancel(); a.tone(l.id, k); last = scope.launch { delay(160); a.toneEnd(l.id) } }
                Box(Modifier.height(52.dp).tap { pad = false }.padding(horizontal = 24.dp), Alignment.Center) { T("Hide keypad", 17, weight = 600) }
        }
        @Composable fun buttons() {
                val speaker = audio.route == CallAudioState.ROUTE_SPEAKER
                val bt = audio.routes and CallAudioState.ROUTE_BLUETOOTH != 0
                val on = l.ended == null
                val cells = buildList<@Composable () -> Unit> {
                    if (held != null) {
                        add { Circle(I.swap, "Swap", enabled = on) { a.swap(l.id, held.id) } }
                        add { Circle(I.merge, "Merge", enabled = on && l.canMerge) { a.merge(l.id) } }
                    }
                    if (held == null) add { Circle(I.mute, "Mute", audio.muted, on) { a.mute(!audio.muted) } }
                    if (held == null) add { Circle(I.speaker, if (bt) when (audio.route) { CallAudioState.ROUTE_BLUETOOTH -> "Bluetooth"; CallAudioState.ROUTE_SPEAKER -> "Speaker"; else -> "Audio" } else "Speaker", speaker, on) { if (bt) routes = true else a.route(if (speaker) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER) } }
                    add { Circle(I.keypad, "Keypad", enabled = on) { pad = true } }
                    if (held != null) { add { Circle(I.mute, "Mute", audio.muted, on) { a.mute(!audio.muted) } }
                        add { Circle(I.speaker, "Speaker", speaker, on) { if (bt) routes = true else a.route(if (speaker) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER) } } }
                    add { Circle(I.pause, "Hold", l.held, on && l.canHold && (l.live || l.held)) { a.hold(l.id, !l.held) } }
                    if (held == null) {
                        if (l.canMerge) add { Circle(I.merge, "Merge", enabled = on) { a.merge(l.id) } } else add { Circle(I.add, "Add call", enabled = on && l.live) { a.add() } }
                        add { Circle(I.msg, "Message", enabled = l.person.number != null) { a.message(l) } }
                    }
                }
                Column(Modifier.padding(horizontal = 28.dp), Arrangement.spacedBy(if (small) 16.dp else 28.dp)) {
                    cells.chunked(3).forEach { r -> Row { r.forEach { Box(Modifier.weight(1f), Alignment.Center) { it() } } } }
                }
        }
        @Composable fun end() {
            Row(Modifier.padding(start = 28.dp, end = 28.dp, bottom = 28.dp).fillMaxWidth().height(72.dp).clip(CircleShape).background(C.end).tap("End call", l.ended == null) { a.end(l.id) }, Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Ic(I.phone, 28, C.onEnd); T("End call", 19, weight = 600, color = C.onEnd)
            }
        }
        // Held sideways, who it is sits beside the buttons, so nothing falls off the screen.
        if (wide) Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                other(); Spacer(Modifier.weight(1f)); if (held == null) who() else { T(l.title, 28, Modifier.padding(horizontal = 24.dp), 600); T(status, 18, color = C.soft) }; Spacer(Modifier.weight(1f)); end()
            }
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) { if (pad) keys() else buttons() }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            other()
            if (pad) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Face(l.title, l.person.contact?.photo, 60.dp, unknown = l.person.contact == null && !l.conference); T(l.title, 24, Modifier.weight(1f), 600); T(status, 17, color = C.soft)
                }
                Spacer(Modifier.weight(1f))
                keys()
                Spacer(Modifier.weight(1f))
            } else {
                Spacer(Modifier.height(if (held != null || small) 24.dp else 44.dp))
                who()
                Spacer(Modifier.weight(1f))
                buttons()
                Spacer(Modifier.weight(1f))
            }
            end()
        }
    }
    if (routes) Sheet({ routes = false }) {
        SheetTitle("Play sound on")
        listOf(CallAudioState.ROUTE_BLUETOOTH to "Bluetooth", CallAudioState.ROUTE_SPEAKER to "Speaker", CallAudioState.ROUTE_WIRED_HEADSET to "Headphones", CallAudioState.ROUTE_EARPIECE to "Phone").filter { audio.routes and it.first != 0 }.forEach { (r, t) ->
            Option(t, right = { if (audio.route == r) Ic(I.check, 24, C.ink) }) { routes = false; a.route(r) }
        }
        SheetCancel { routes = false }
    }
}

fun clock(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s.coerceAtLeast(0) / 60, s.coerceAtLeast(0) % 60)

@Composable
private fun Circle(i: ImageVector, t: String, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) = Column(
    Modifier.clickable(enabled, role = Role.Button, onClick = onClick).semantics { selected = on }, Arrangement.spacedBy(9.dp), Alignment.CenterHorizontally,
) {
    val k = if (enabled) 1f else .35f
    Box(Modifier.size(72.dp).clip(CircleShape).background((if (on) C.white else C.field).copy(alpha = k)), Alignment.Center) { Ic(i, 30, (if (on) C.ink else C.white).copy(alpha = k)) }
    T(t, 15, weight = 500, color = C.white.copy(alpha = k), most = 1.2f)
}
