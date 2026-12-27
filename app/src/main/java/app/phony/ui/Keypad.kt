package app.phony.ui

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.phony.data.*

/** People whose number contains the digits, or whose name spells them. */
fun dialMatches(all: List<Contact>, typed: String): List<Pair<Contact, Num>> {
    val d = typed.filter { it.isDigit() }; if (d.isEmpty()) return emptyList()
    val spelled = ArrayList<Pair<Contact, Num>>(); val numbered = ArrayList<Pair<Contact, Num>>()
    for (c in all) {
        val n = c.numbers.firstOrNull() ?: continue
        val byNumber = c.numbers.indices.firstOrNull { d in c.digits[it] || d in c.numbers[it].key }?.let { c.numbers[it] }
        val byName = d.length >= 2 && c.spelled.any { it.startsWith(d) }
        if (byName) spelled += c to n else if (byNumber != null) numbered += c to byNumber
    }
    return spelled + numbered
}

val TONES = mapOf('1' to 1, '2' to 2, '3' to 3, '4' to 4, '5' to 5, '6' to 6, '7' to 7, '8' to 8, '9' to 9, '0' to 0, '*' to ToneGenerator.TONE_DTMF_S, '#' to ToneGenerator.TONE_DTMF_P)

@Composable
fun Keypad(num: String, onNum: (String) -> Unit, contacts: List<Contact>, onClose: () -> Unit, onAct: (Act, String) -> Unit, onPerson: (Contact, Num) -> Unit, onAdd: (String) -> Unit, onVoicemail: () -> Unit) {
    val c = LocalContext.current
    // Silent phones, and phones with keypad tones turned off, stay silent.
    val loud = remember { c.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL && Settings.System.getInt(c.contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1 }
    val tone = remember { if (!loud) null else runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 60) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }
    val found = remember(num, contacts) { dialMatches(contacts, num).take(2) }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val tight = maxHeight < 740.dp
        val short = maxHeight < 700.dp
        val wide = maxWidth > maxHeight && maxHeight < 520.dp
        val key = if (maxHeight < 640.dp) 54 else if (tight) 62 else 72
        @Composable fun found() {
                found.take(if (short) 1 else 2).forEach { (c, n) ->
                    Row(Modifier.fillMaxWidth().height(grown(60)).clickable { onPerson(c, n) }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Face(c.name, c.photo, 48.dp); if (largeText) Column(Modifier.weight(1f)) { T(c.name, 18, weight = 500, most = 1.5f); T(pretty(n.number), 16, color = C.soft, most = 1.5f) }
                        else { T(c.name, 18, Modifier.weight(1f), 500); T(pretty(n.number), 16, color = C.soft) }
                    }
                }
                if (found.isEmpty() && num.count { it.isDigit() } > 3) Row(Modifier.height(60.dp).tap { onAdd(num) }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Ic(I.add, 24); T("Add to contacts", 17, weight = 500) }
        }
        @Composable fun number() {
            Row(Modifier.fillMaxWidth().height(60.dp).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val shown = if (num.any { it in "*#,;" }) num else pretty(num)
                T(shown, if (shown.length > 14) 26 else 36, Modifier.weight(1f).padding(start = 56.dp).semantics { contentDescription = "Number $num" }, 500, most = 1.15f, align = TextAlign.Center)
                if (num.isNotEmpty()) Box(Modifier.size(48.dp).clip(CircleShape).combinedClickable(onLongClickLabel = "Clear", onLongClick = { onNum("") }) { onNum(num.dropLast(1)) }.semantics { contentDescription = "Delete last digit" }, Alignment.Center) { Ic(I.del, 26) }
                else Spacer(Modifier.size(48.dp))
            }
        }
        @Composable fun keys() {
            Pad(Modifier.padding(horizontal = 28.dp, vertical = 12.dp), key, onLong = { k ->
                when (k) { '0' -> onNum("$num+"); '1' -> if (num.isEmpty()) onVoicemail() else onNum(num + k); '*' -> onNum("$num,"); '#' -> onNum("$num;"); else -> onNum(num + k) }
            }) { k -> TONES[k]?.let { tone?.startTone(it, 120) }; onNum(num + k) }
        }
        @Composable fun actions() {
            ActionRow(Modifier.padding(start = 28.dp, end = 28.dp, bottom = 20.dp)) { onAct(it, num) }
        }
        // Held sideways, the keys sit beside the number, so the call buttons stay on the screen.
        if (wide) Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Head("Keypad", onClose); number()
                Column(Modifier.weight(1f).padding(horizontal = 20.dp)) { found() }
                actions()
            }
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Center) { keys() }
        } else Column(Modifier.fillMaxSize()) {
            Head("Keypad", onClose)
            Column(Modifier.weight(1f).padding(horizontal = 20.dp, vertical = 8.dp)) { found() }
            number(); keys(); actions()
        }
    }
}
