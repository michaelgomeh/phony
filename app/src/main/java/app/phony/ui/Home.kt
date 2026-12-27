package app.phony.ui

import android.provider.CallLog.Calls
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.phony.data.*
import kotlin.math.min
import kotlin.math.roundToInt

/** What the Recents list shows. */
enum class Filter(val label: String, private val calls: (Int) -> Boolean) {
    All("All", { true }), Messages("Messages", { false }), Missed("Missed", { it != Calls.REJECTED_TYPE && it != Calls.BLOCKED_TYPE && History.isMissed(it) }), Incoming("Incoming", { it == Calls.INCOMING_TYPE || it == Calls.REJECTED_TYPE || it == Calls.ANSWERED_EXTERNALLY_TYPE }), Outgoing("Outgoing", { it == Calls.OUTGOING_TYPE });
    fun fits(r: Recent) = if (r.note != null) this == All || this == Messages else calls(r.type)
}
private val filters = Filter.entries.filter { !app.phony.BuildConfig.PLAY || it != Filter.Messages }

enum class Tab(val label: String) { All("All"), Favorites("Favorites"), Recents("Recents") }

/** A face being pulled. Positions are in the window. */
data class Pull(val row: Any, val person: Person, val from: Offset, val radius: Float, val at: Offset, val hot: Act?)

class HomeState(tab: Tab = Tab.Favorites) {
    var tab by mutableStateOf(tab)
    var query by mutableStateOf("")
    var pull by mutableStateOf<Pull?>(null)
    var filter by mutableStateOf(Filter.All)
    val found = LazyListState()
    val lists = Tab.entries.associateWith { LazyListState() }
}

fun search(all: List<Contact>, q: String): List<Contact> {
    val t = q.trim(); if (t.isEmpty()) return all
    val digits = t.filter { it.isDigit() }
    val words = t.lowercase().split(' ').filter { it.isNotEmpty() }
    return all.filter { c ->
        words.all { w -> w in c.plain } || (digits.length >= 2 && t.none { it.isLetter() } && (c.digits.any { digits in it } || c.numbers.any { digits in it.key }))
    }.sortedByDescending { c -> c.words.any { it.startsWith(words.first()) } }
}

@Composable
fun Home(
    s: HomeState, contacts: List<Contact>?, recents: List<Recent>, onOpen: (Person) -> Unit, onDrop: (Person, Act) -> Unit,
    onMenu: () -> Unit, onEditFavorites: () -> Unit, onAdd: () -> Unit, onKeypad: () -> Unit, onSetup: () -> Unit, unfinished: Boolean = false, onCall: String? = null, onReturn: () -> Unit = {}, onApp: (Act) -> Unit = {},
    hits: List<Hit> = emptyList(), onHit: (Hit) -> Unit = { onOpen(it.person) }, /** A message in Recents was tapped. */ onTalk: (Recent) -> Unit = { onOpen(it.person) },
) {
    val rails = remember(Circles.shown) { mutableStateMapOf<Act, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val haptic = LocalHapticFeedback.current
    // The finger moves many times a second, so only the cord itself follows it. The rest changes with the circle it is on.
    val hot by remember(s) { derivedStateOf { s.pull?.hot } }
    val held by remember(s) { derivedStateOf { s.pull?.row } }
    val who by remember(s) { derivedStateOf { s.pull?.person } }
    val slack = with(LocalDensity.current) { 20.dp.toPx() }

    val start = remember(s) { { p: Pull -> s.pull = p } }
    val end = remember(s) { { s.pull = null } }
    val move = remember(s, rails, haptic, slack) {
        fun hit(p: Offset): Act? {
            val left = rails.values.minOfOrNull { it.left } ?: return null
            if (p.x < left - slack) return null
            return rails.entries.minByOrNull { (_, r) -> if (p.y < r.top) r.top - p.y else if (p.y > r.bottom) p.y - r.bottom else 0f }?.key
        }
        { p: Pull, at: Offset ->
            val on = hit(at)
            if (on != null && on != p.hot) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            s.pull = p.copy(at = at, hot = on)
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp).height(44.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                val h = hot; val p = who
                if (h != null && p != null) T("${h.verb} ${p.first}", 28, weight = 600, color = h.color.words())
                else {
                    Tab.entries.forEach { t ->
                        Box(Modifier.fillMaxHeight().clickable(role = Role.Tab) { s.tab = t; s.query = "" }.semantics { selected = s.tab == t }, Alignment.Center) {
                            T(t.label, 24, weight = 600, most = 1.12f, color = if (s.tab == t) C.on else if (Backdrop.pic != null) C.soft.copy(alpha = .85f) else C.quiet)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Glyph(I.more, "Menu", onClick = onMenu)
                }
            }
            if (onCall != null) Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 6.dp).fillMaxWidth().height(44.dp).clip(CircleShape).background(C.wa).tap(onClick = onReturn).padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Ic(I.phone, 20, C.ink); T("Back to call with $onCall", 16, weight = 600, color = C.ink)
            } else if (unfinished) Row(Modifier.padding(start = 20.dp, top = 6.dp).height(44.dp).tap(onClick = onSetup), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(C.msg)); T("Finish setting up", 16, weight = 500, underline = true)
            }
            Row(Modifier.weight(1f).padding(top = if (onCall != null) 12.dp else if (unfinished) 6.dp else 24.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when {
                        contacts == null && !Repo.canContacts -> Empty("Phony can't see your contacts yet.", "Set up Phony", onSetup)
                        contacts == null -> Unit
                        // Searching looks everywhere, whichever tab is open.
                        s.query.isNotBlank() -> {
                            val people = remember(contacts, s.query) { search(contacts, s.query) }
                            val calls = remember(recents, s.query, contacts) { recents.filter { it.note == null }.filter { it.person.name.contains(s.query.trim(), true) || it.person.number.orEmpty().contains(s.query.trim()) }.take(20) }
                            if (people.isEmpty() && calls.isEmpty() && hits.isEmpty()) Empty("Nothing found. Try fewer letters.")
                            LazyColumn(Modifier.fillMaxSize().fades(s.found), s.found) {
                                fun title(t: String) = item(key = t) { T(t, 16, Modifier.padding(start = 20.dp, top = 12.dp, bottom = 6.dp), 600, C.soft) }
                                if (people.isNotEmpty()) title("People")
                                itemsIndexed(people, key = { _, c -> "p${c.id}" }) { _, c -> PersonRow("p${c.id}", remember(c) { Person(c, null) }, 64, 48, 18, held, onOpen, onDrop, start, move, end, s) }
                                if (calls.isNotEmpty()) title("Calls")
                                itemsIndexed(calls, key = { i, r -> "c$i:${r.date}" }) { i, r ->
                                    PersonRow("c$i:${r.date}", r.person, 74, 48, 18, held, onOpen, onDrop, start, move, end, s) { T(History.recentLine(r), 15, most = 1.35f, color = if (History.isMissed(r.type)) C.missed else C.sub) }
                                }
                                if (hits.isNotEmpty()) title("Messages")
                                itemsIndexed(hits, key = { i, h -> "m$i:${h.date}" }) { i, h ->
                                    PersonRow("m$i:${h.date}", h.person, 96, 48, 18, held, { onHit(h) }, onDrop, start, move, end, s) {
                                        T(History.around(h.text, s.query), 15, color = C.on, lines = 2); T("${if (h.kind == Act.Message) "Message" else "WhatsApp"}, ${History.day(h.date).let { if (it == "Today") History.time(h.date) else it.lowercase().takeIf { x -> x == "yesterday" } ?: it }}", 14, color = h.kind.color.words())
                                    }
                                }
                            }
                        }
                        s.tab == Tab.Recents -> Column {
                            val list = remember(recents, s.filter) { recents.filter { s.filter.fits(it) } }
                            if (recents.isNotEmpty()) Chips(filters.map { it.label }, filters.indexOf(s.filter), Modifier.horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 8.dp, bottom = 10.dp)) { s.filter = filters[it] }
                            if (list.isEmpty()) { if (Repo.canCalls) Empty(if (recents.isEmpty()) if (app.phony.BuildConfig.PLAY) "Your calls show up here." else "Your calls and messages show up here." else if (s.filter == Filter.Messages) "No messages yet." else "No ${s.filter.label.lowercase()} calls.") else Empty("Phony can't see your calls yet.", "Set up Phony", onSetup) }
                            LazyColumn(Modifier.fillMaxSize().fades(s.lists[s.tab]!!), s.lists[s.tab]!!) {
                                itemsIndexed(list, key = { _, r -> "${r.date}:${r.person.number}:${r.note?.act}:${r.person.contact?.id ?: r.person.label}" }) { _, r ->
                                    val n = r.note
                                    if (n != null) PersonRow("n${r.date}:${r.person.name}", r.person, 96, 48, 18, held, { onTalk(r) }, onDrop, start, move, end, s, onOpen) {
                                        T(n.text.replace('\n', ' '), 15, color = C.on); T(History.noteLine(r), 14, most = 1.35f, color = n.act.color.words())
                                    } else
                                    PersonRow("${r.date}:${r.person.number}", r.person, 74, 48, 18, held, onOpen, onDrop, start, move, end, s) {
                                        T(History.recentLine(r), 15, most = 1.35f, color = if (History.isMissed(r.type)) C.missed else C.sub)
                                    }
                                }
                            }
                        }
                        else -> {
                            val fav = s.tab == Tab.Favorites
                            val list = remember(contacts, s.tab) { if (fav) contacts.filter { it.starred } else contacts }
                            if (list.isEmpty()) when {
                                fav -> Empty("Star the people you reach most.", "Choose favorites", onEditFavorites)
                                else -> Empty("No contacts yet.", "Add a contact", onAdd)
                            }
                            LazyColumn(Modifier.fillMaxSize().fades(s.lists[s.tab]!!), s.lists[s.tab]!!) {
                                itemsIndexed(list, key = { _, c -> c.id }) { _, c ->
                                    val p = remember(c) { Person(c, null) }
                                    PersonRow(c.id, p, 64, 48, 18, held, onOpen, onDrop, start, move, end, s)
                                }
                            }
                        }
                    }
                }
                Column(Modifier.padding(start = 12.dp, end = 12.dp).width(100.dp).fillMaxHeight().clip(CircleShape).background(animateColorAsState((if (held != null) C.lit else C.panel).copy(alpha = if (Backdrop.pic != null) .72f else 1f), label = "rail").value).padding(vertical = 10.dp)) {
                    Circles.shown.forEach { a -> Target(a, hot == a, Modifier.weight(1f), { onApp(a) }) { rails[a] = it } }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 20.dp, bottom = 16.dp), Arrangement.spacedBy(8.dp)) {
                Input(s.query, { s.query = it }, Modifier.weight(1f), "Search", "Search contacts", KeyboardOptions(KeyboardCapitalization.Words), I.search, 26)
                Box(Modifier.size(52.dp).clip(CircleShape).background(C.field).tap("New contact", onClick = onAdd), Alignment.Center) { Ic(I.add, 26) }
                Box(Modifier.size(52.dp).clip(CircleShape).background(C.on).tap("Keypad", onClick = onKeypad), Alignment.Center) { Ic(I.keypad, 26, C.over) }
            }
        }
        Cord(s, origin)
    }
}

/** The line from a face to the finger, with the face at its end. */
@Composable
private fun Cord(s: HomeState, origin: Offset) {
    val tint by animateColorAsState(s.pull?.hot?.color ?: C.on, label = "cord")
    // Let go over nothing, the face springs back to where it came from.
    var last by remember { mutableStateOf<Pull?>(null) }
    val away = remember { Animatable(0f) }
    LaunchedEffect(s.pull == null) {
        if (s.pull != null) { away.snapTo(1f); return@LaunchedEffect }
        if (last != null && last?.hot == null) away.animateTo(0f, tween(200, easing = FastOutSlowInEasing))
        last = null
    }
    SideEffect { s.pull?.let { last = it } }
    val now = s.pull; val pull = now ?: last?.takeIf { it.hot == null }?.let { it.copy(at = it.from + (it.at - it.from) * away.value) } ?: return
    Canvas(Modifier.fillMaxSize()) {
        val from = pull.from - origin; val at = pull.at - origin
        val d = at - from; val len = d.getDistance().coerceAtLeast(1f)
        drawCircle(tint, pull.radius + 3.dp.toPx(), from, style = Stroke(3.dp.toPx()))
        if (len > pull.radius) {
            val start = from + d * ((pull.radius + 3.dp.toPx()) / len)
            val sag = min(70.dp.toPx(), len * .28f)
            drawPath(Path().apply { moveTo(start.x, start.y); quadraticTo(from.x + d.x / 2, from.y + d.y / 2 + sag, at.x, at.y) }, tint, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
        }
    }
    val half = with(LocalDensity.current) { 41.dp.toPx() }
    Box(Modifier.offset { (pull.at - origin).let { IntOffset((it.x - half).roundToInt(), (it.y - half).roundToInt()) } }.size(82.dp).clip(CircleShape).background(tint).padding(5.dp)) {
        Face(pull.person.name, pull.person.contact?.photo, 72.dp, unknown = pull.person.contact == null && pull.person.label == null)
    }
}

@Composable
private fun Target(a: Act, hot: Boolean, modifier: Modifier, onTap: () -> Unit, onPlace: (Rect) -> Unit) {
    val k by animateFloatAsState(if (hot) 1.12f else 1f, label = "target")
    BoxWithConstraints(modifier.fillMaxWidth().onGloballyPositioned { onPlace(it.boundsInRoot()) }.clip(androidx.compose.foundation.shape.RoundedCornerShape(50.dp)).tap("Open ${a.label}", onClick = onTap), Alignment.Center) {
        // The keyboard can squeeze the rail, so the circle gives way before it overlaps.
        val label = maxHeight >= 64.dp; val size = minOf(76.dp, maxHeight - if (label) 29.dp else 6.dp)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.size(size).scale(k).then(if (hot) Modifier.border(4.dp, a.color, CircleShape).padding(size * .1f) else Modifier).clip(CircleShape).background(a.color), Alignment.Center) {
                Ic(a.icon, (size.value * .45f).toInt(), C.ink)
            }
            if (label) T(a.label, 13, weight = 500, most = 1.12f)
        }
    }
}

@Composable
private fun Empty(text: String, button: String? = null, onClick: () -> Unit = {}) = Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp)) {
    T(text, 17, lines = 4)
    button?.let { Small(it, onClick = onClick) }
}

@Composable
private fun PersonRow(
    id: Any, p: Person, height: Int, face: Int, size: Int, held: Any?, onOpen: (Person) -> Unit, onDrop: (Person, Act) -> Unit,
    onStart: (Pull) -> Unit, onMove: (Pull, Offset) -> Unit, onEnd: () -> Unit, s: HomeState, /** Tapping the face, when that does something else. */ onFace: ((Person) -> Unit)? = null, sub: (@Composable () -> Unit)? = null,
) {
    var row by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var spot by remember { mutableStateOf(Rect.Zero) }
    val person by rememberUpdatedState(p); val drop by rememberUpdatedState(onDrop); val moved by rememberUpdatedState(onMove)
    Row(
        Modifier.fillMaxWidth().height(grown(height)).onGloballyPositioned { row = it }
            .pointerInput(id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Sideways starts the cord. Up and down is left to the list.
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                    val at = row?.takeIf { it.isAttached }?.localToRoot(start.position) ?: return@awaitEachGesture
                    onStart(Pull(id, person, spot.center, spot.width / 2, at, null))
                    var ok = false
                    try {
                        ok = drag(start.id) { c ->
                            if (c.positionChange() != Offset.Zero) c.consume()
                            val r = row; val now = s.pull
                            if (r != null && r.isAttached && now != null) moved(now, r.localToRoot(c.position))
                        }
                    } finally {
                        val hot = s.pull?.hot
                        onEnd()
                        if (ok && hot != null) drop(person, hot)
                    }
                }
            }
            .clickable { onOpen(p) }
            .semantics { customActions = Circles.shown.map { a -> CustomAccessibilityAction(a.verb) { onDrop(p, a); true } } + listOfNotNull(onFace?.let { f -> CustomAccessibilityAction("See history") { f(p); true } }) }
            .padding(start = 20.dp, end = 8.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Face(p.name, p.contact?.photo, face.dp, Modifier.onGloballyPositioned { spot = it.boundsInRoot().let { b -> if (b.width > 0) Rect(it.positionInRoot(), androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) else b } }
            .then(if (onFace != null) Modifier.clip(CircleShape).clickable { onFace(p) } else Modifier).alpha(if (held == id) .35f else 1f), unknown = p.contact == null && p.label == null)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { T(p.name, size, weight = 500, lines = if (largeText && sub == null) 2 else 1, most = if (p.contact == null) 1.15f else 9f); sub?.invoke() }
    }
}

/** Asks which of several numbers to use. */
@Composable
fun NumberSheet(p: Person, a: Act, numbers: List<Num>, onCancel: () -> Unit, offerKeep: Boolean = true, onPick: (Num, Boolean) -> Unit) {
    var keep by remember { mutableStateOf(true) }
    val how = when (a) { Act.Phone -> "Which number for ${p.first}?"; Act.WhatsApp -> "Which number for ${p.first} on WhatsApp?"; Act.Message -> "Message which number for ${p.first}?"; Act.Speaker -> "Which number for ${p.first} on speaker?"; Act.Video -> "Which number for ${p.first} on WhatsApp video?"; Act.Email -> "Which email for ${p.first}?"; Act.Maps -> "Which address for ${p.first}?"; else -> "Which number for ${p.first} on ${a.base.label}?" }
    Sheet(onCancel, a.color) {
        SheetTitle(how)
        numbers.forEach { n ->
            Row(Modifier.fillMaxWidth().height(grown(72)).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).background(C.ink).tap { onPick(n, keep) }.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { T(n.label, 18, weight = 600, color = C.white); T(if (a == Act.Email || a == Act.Maps) n.number else pretty(n.number), 16, color = Look.DARK.soft) }
                Ic(a.icon, 28, a.color)
            }
        }
        if (offerKeep) CheckRow("Remember for ${p.first}", keep) { keep = it }
        SheetCancel(underline = true, onClick = onCancel)
    }
}

@Composable
fun EditFavorites(contacts: List<Contact>, onStar: (Contact, Boolean) -> Unit, onDone: () -> Unit) = Column(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding()) {
    T("Edit favorites", 28, Modifier.padding(start = 20.dp, top = 16.dp, bottom = 16.dp), 600)
    LazyColumn(Modifier.weight(1f), rememberLazyListState()) {
        itemsIndexed(contacts, key = { _, c -> c.id }) { _, c ->
            Row(Modifier.fillMaxWidth().height(grown(64)).clickable(role = Role.Switch) { onStar(c, !c.starred) }.semantics { selected = c.starred }.padding(start = 20.dp, end = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Face(c.name, c.photo, 48.dp)
                T(c.name, 18, Modifier.weight(1f), 500)
                Ic(if (c.starred) I.starOn else I.star, 30, if (c.starred) star() else C.quiet)
            }
        }
    }
    Big("Done", Modifier.padding(horizontal = 20.dp, vertical = 16.dp), onClick = onDone)
}
