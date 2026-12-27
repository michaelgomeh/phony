package app.phony.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.phony.data.*

/** Everything about one person: ways to reach them, then all calls, WhatsApp and texts by day. */
@Composable
fun PersonPage(
    p: Person, events: List<Event>?, whatsappOn: Boolean, onBack: () -> Unit, onAct: (Act) -> Unit, onStar: (Boolean) -> Unit, onEdit: () -> Unit,
    onAdd: () -> Unit, onMore: () -> Unit, onSetup: () -> Unit, start: Act? = null,
) {
    var only by remember { mutableStateOf(start) }
    val shown = remember(events, only) { events?.filter { only == null || it.kind == only }?.groupBy { History.day(it.date) } }
    Column(Modifier.fillMaxSize().background(C.ground)) {
        Column(Modifier.fillMaxWidth().background(C.panel).statusBarsPadding().padding(bottom = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(I.back, "Back", onClick = onBack)
                Spacer(Modifier.weight(1f))
                p.contact?.let { c ->
                    Glyph(if (c.starred) I.starOn else I.star, if (c.starred) "Remove from favorites" else "Add to favorites", tint = if (c.starred) star() else C.on) { onStar(!c.starred) }
                    Glyph(I.edit, "Edit contact", onClick = onEdit)
                }
                Glyph(I.more, "More", onClick = onMore)
            }
            Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Face(p.name, p.contact?.photo, 68.dp, unknown = p.contact == null)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    T(p.name, 27, weight = 600, lines = 2)
                    if (p.contact == null) { if (p.number != null) Box(Modifier.tap(onClick = onAdd).padding(vertical = 4.dp)) { T("Add to contacts", 16, weight = 500, underline = true) } }
                    else p.numbers.forEach { T("${it.label}, ${pretty(it.number)}", 15, color = C.soft, lines = 2) }
                    p.contact?.emails?.forEach { T(it.number, 15, color = C.soft, lines = 2) }
                    if (p.contact != null && p.numbers.isEmpty()) T("No number saved", 15, color = C.soft)
                }
            }
            ActionRow(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), onAct = onAct)
            (Circles.shown - Act.MAIN.toSet()).takeIf { it.isNotEmpty() }?.let { l -> l.chunked(if (l.size == 4) 4 else 3).forEach { r -> ActionRow(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp), r, 66, onAct) } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), Arrangement.SpaceBetween) {
            (listOf<Act?>(null) + if (app.phony.BuildConfig.PLAY) listOf(Act.Phone, Act.WhatsApp) else Act.MAIN).forEach { a ->
                val on = only == a
                Box(Modifier.height(44.dp).clip(CircleShape).background(if (on) C.on else C.ground).clickable(role = Role.Tab) { only = a }.semantics { selected = on }.padding(horizontal = 13.dp), Alignment.Center) {
                    T(when (a) { null -> "All"; Act.Phone -> "Calls"; else -> a.label }, 15, weight = 600, most = 1.05f, color = if (on) C.over else C.on)
                }
            }
        }
        val list = rememberLazyListState()
        LazyColumn(Modifier.fillMaxSize().fades(list, false), list, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
            if (only == Act.WhatsApp) item {
                Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
                    T("WhatsApp doesn't let other apps read old chats. " + (if (app.phony.BuildConfig.PLAY) "" else if (whatsappOn) "Phony saves messages you receive from now on. " else "Phony can save messages you receive from now on. ") +
                        (if (app.phony.BuildConfig.PLAY) "To add one, open" else "To add the older ones, open") + " the chat in WhatsApp, tap the menu, More, Export chat, then choose Phony.", 15, color = C.soft, lines = 20, lineHeight = 21.sp)
                    if (!whatsappOn && !app.phony.BuildConfig.PLAY) Small("Turn on", onClick = onSetup)
                }
            }
            if (shown != null && shown.isEmpty()) item { T(if (only == null) "No calls or messages yet." else "Nothing here yet.", 17, Modifier.padding(vertical = 16.dp)) }
            shown?.forEach { (day, xs) ->
                item(key = "d$day") { T(day, 16, Modifier.padding(top = 14.dp, bottom = 4.dp), 600, C.soft) }
                items(xs) { EventRow(it) }
            }
        }
    }
}

@Composable
private fun EventRow(e: Event) {
    var open by remember(e) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 10.dp), Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(e.kind.color), Alignment.Center) { Ic(e.kind.icon, 21, C.ink) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            T(e.what, 17, weight = 500, lines = if (open) 200 else 3, lineHeight = 23.sp)
            T(e.sub, 15, color = if (e.missed) C.missed else C.sub, lines = 2)
        }
        T(History.time(e.date), 15, color = C.sub, most = 1.3f)
    }
}
