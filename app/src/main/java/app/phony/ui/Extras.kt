package app.phony.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.phony.data.*
import kotlin.math.roundToInt

/** Shown at the bottom of the screen when a call ends. */
@Composable
fun AfterStrip(p: Person, seconds: Long, onWhatsApp: () -> Unit, onRedial: () -> Unit, onSave: () -> Unit, onClose: () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(C.panel).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 18.dp), Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Face(p.name, p.contact?.photo, 48.dp, unknown = p.contact == null)
            Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(3.dp)) { T(p.name, 19, weight = 600); T(if (seconds > 0) "Call ended, ${History.duration(seconds)}" else "No answer", 15, color = C.soft) }
            Glyph(I.close, "Close", onClick = onClose)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            @Composable fun b(a: Act, icon: androidx.compose.ui.graphics.vector.ImageVector, t: String, f: () -> Unit) =
                Column(Modifier.weight(1f).height(68.dp).clip(RoundedCornerShape(24.dp)).background(a.color).tap(onClick = f), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Ic(icon, 24, C.ink); T(t, 15, weight = 600, color = C.ink, most = 1.15f) }
            b(Act.WhatsApp, I.wa, "WhatsApp", onWhatsApp)
            b(Act.Phone, I.phone, "Redial", onRedial)
            if (p.contact == null) b(Act.Message, I.add, "Save", onSave)
        }
    }

private fun List<Act>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

/** Drag the handles to change the order of the circles. */
@Composable
fun CirclesScreen(shown: List<Act>, onChange: (List<Act>) -> Unit, onClose: () -> Unit) = Column(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding()) {
    Head("Circles", onClose)
    val now by rememberUpdatedState(shown); val change by rememberUpdatedState(onChange)
    var held by remember { mutableStateOf<Act?>(null) }
    var dy by remember { mutableFloatStateOf(0f) }
    val rowHeight = grown(64)
    val h = with(LocalDensity.current) { rowHeight.toPx() }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        T("Drag to change the order. Up to ${Circles.MAX} fit.", 16, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 10.dp), color = C.soft, lines = 2)
        @Composable fun row(a: Act, m: Modifier, right: @Composable RowScope.() -> Unit) = Row(m.fillMaxWidth().height(rowHeight).padding(start = 20.dp, end = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(a.color), Alignment.Center) { Ic(a.icon, 23, C.ink) }
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { T(a.label, 18, weight = 500); T(a.about, 14, color = C.sub, most = 1.3f) }
            right()
        }
        shown.forEach { a ->
            key(a) {
                row(a, Modifier.zIndex(if (held == a) 1f else 0f).offset { IntOffset(0, if (held == a) dy.roundToInt() else 0) }.background(if (held == a) C.lit else C.ground)) {
                    if (shown.size > 1) Glyph(I.close, "Hide ${a.label}", 20, C.quiet) { onChange(shown - a) }
                    Box(Modifier.size(48.dp).semantics {
                        contentDescription = "Move ${a.label}"
                        customActions = listOf(CustomAccessibilityAction("Move up") { now.indexOf(a).let { i -> (i > 0).also { if (it) change(now.moved(i, i - 1)) } } }, CustomAccessibilityAction("Move down") { now.indexOf(a).let { i -> (i < now.lastIndex).also { if (it) change(now.moved(i, i + 1)) } } })
                    }.pointerInput(a) {
                        detectDragGestures(onDragStart = { held = a; dy = 0f }, onDragEnd = { held = null }, onDragCancel = { held = null }) { c, m ->
                            c.consume(); dy += m.y
                            val i = now.indexOf(a)
                            if (dy > h * .6f && i < now.lastIndex) { change(now.moved(i, i + 1)); dy -= h } else if (dy < -h * .6f && i > 0) { change(now.moved(i, i - 1)); dy += h }
                        }
                    }, Alignment.Center) { Ic(I.grip, 24, C.soft) }
                }
            }
        }
        val rest = Act.entries - shown.toSet()
        if (rest.isNotEmpty()) T("Not shown", 16, Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp), 600, C.soft)
        rest.forEach { a -> key(a) { row(a, Modifier) { val full = shown.size >= Circles.MAX; Glyph(I.add, "Show ${a.label}", 26, if (full) C.lit else C.on) { if (!full) onChange(shown + a) } } } }
    }
}

@Composable
fun Chips(all: List<String>, at: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) = Row(modifier, Arrangement.spacedBy(6.dp)) {
    all.forEachIndexed { i, t ->
        Box(Modifier.height(40.dp).clip(CircleShape).background(if (i == at) C.on else C.field).clickable(role = Role.Tab) { onPick(i) }.semantics { selected = i == at }.padding(horizontal = 13.dp), Alignment.Center) { T(t, 15, weight = 600, most = 1.2f, color = if (i == at) C.over else C.on) }
    }
}

@Composable
fun DupesScreen(found: List<Dupe>?, onMerge: (List<Dupe>) -> Unit, onIgnore: (Dupe) -> Unit, onClose: () -> Unit) = Column(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding()) {
    Head("Merge duplicates", onClose)
    if (found == null) return@Column
    if (found.isEmpty()) { T("No duplicates found.", 17, Modifier.padding(20.dp)); return@Column }
    T("Merged contacts show as one. Nothing is deleted, and you can separate them again from the person’s menu.", 16, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp), color = C.soft, lines = 9, lineHeight = 22.sp)
    val sure = found.filter { it.sure }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(20.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(found, key = { it.id }) { d ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(C.panel).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                T(d.why, 15, color = C.soft)
                d.people.forEach { c ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Face(c.name, c.photo, 44.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { T(c.name, 17, weight = 500, lines = 2); T((c.numbers.map { pretty(it.number) } + c.emails.map { it.number }).joinToString(", ").ifEmpty { "No number" }, 14, color = C.sub, lines = 5) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Small("Merge") { onMerge(listOf(d)) }; Small("Not the same", C.panel, C.on) { onIgnore(d) } }
            }
        }
    }
    if (sure.size > 1) Big("Merge ${sure.size} exact matches", Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) { onMerge(sure) }
}

val PERIODS = listOf("7 days" to 7, "30 days" to 30, "Year" to 365, "All" to null)

@Composable
fun StatsScreen(s: Stats?, period: Int, onPeriod: (Int) -> Unit, onOpen: (Person) -> Unit, onClose: () -> Unit) = Column(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding()) {
    Head("Call stats", onClose)
    Chips(PERIODS.map { it.first }, period, Modifier.padding(horizontal = 20.dp, vertical = 14.dp), onPeriod)
    if (s == null) return@Column
    if (s.calls == 0) { T("No calls in this time.", 17, Modifier.padding(20.dp)); return@Column }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(C.panel).padding(20.dp), Arrangement.spacedBy(6.dp)) {
                T(History.duration(s.seconds), 38, weight = 600); T("talking, in ${s.calls} ${if (s.calls == 1) "call" else "calls"}", 16, color = C.soft)
                Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                    listOf("Outgoing" to s.outgoing, "Incoming" to s.incoming, "Missed" to s.missed).forEach { (t, n) -> Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { T("$n", 24, weight = 600, color = if (t == "Missed") C.missed else C.on); T(t, 15, color = C.soft, most = 1.25f) } }
                }
            }
            if (s.people.isNotEmpty()) T("Who you talk to most", 16, Modifier.padding(start = 20.dp, top = 22.dp, bottom = 6.dp), 600, C.soft)
        }
        val top = s.people.firstOrNull()?.seconds?.coerceAtLeast(1) ?: 1
        items(s.people.take(50)) { r ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(r.person) }.padding(horizontal = 20.dp, vertical = 9.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Face(r.person.name, r.person.contact?.photo, 48.dp, unknown = r.person.contact == null)
                Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { T(r.person.name, 17, Modifier.weight(1f), 500); T(History.duration(r.seconds), 15, weight = 500) }
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(C.field)) { Box(Modifier.fillMaxWidth((r.seconds.toFloat() / top).coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(C.phone)) }
                    T("${r.calls} ${if (r.calls == 1) "call" else "calls"}", 14, color = C.sub)
                }
            }
        }
    }
}

/** The privacy policy. Lines that start with #, ## or * are titles and points. */
@Composable
fun PrivacyScreen(text: String, onClose: () -> Unit) = Column(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding()) {
    Head("Privacy policy", onClose)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
        text.lines().filter { it.isNotBlank() && !it.startsWith("# ") }.forEach { l ->
            when {
                l.startsWith("## ") -> T(l.drop(3), 20, Modifier.padding(top = 12.dp), 600, lines = 9)
                l.startsWith("* ") -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { T("•", 16, color = C.soft); T(l.drop(2), 16, Modifier.weight(1f), color = C.soft, lines = 99, lineHeight = 23.sp) }
                else -> T(l, 16, color = C.soft, lines = 99, lineHeight = 23.sp)
            }
        }
    }
}
