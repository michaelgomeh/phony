package app.phony.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Welcome(onStart: () -> Unit) = Column(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding().verticalScroll(rememberScrollState())) {
    Box(Modifier.align(Alignment.CenterHorizontally).size(360.dp, 400.dp)) {
        val ys = listOf(118 to 142, 240 to 242, 362 to 342)
        Canvas(Modifier.fillMaxSize()) {
            ys.forEachIndexed { i, (r, l) ->
                val p = Path().apply { moveTo(100.dp.toPx(), l.dp.toPx() - 30.dp.toPx()); quadraticTo(175.dp.toPx(), l.dp.toPx() + 25.dp.toPx(), 250.dp.toPx(), r.dp.toPx() - 34.dp.toPx()) }
                drawPath(p, Act.MAIN[i].color, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        listOf("Anna", "Ben", "Mom").forEachIndexed { i, n -> Face(n, null, 84.dp, Modifier.offset(16.dp, (ys[i].second - 72).dp)) }
        Act.MAIN.forEachIndexed { i, a -> Box(Modifier.offset(250.dp, (ys[i].first - 72).dp).size(76.dp).clip(CircleShape).background(a.color), Alignment.Center) { Ic(a.icon, 34, C.ink) } }
    }
    Spacer(Modifier.weight(1f))
    Column(Modifier.padding(horizontal = 28.dp, vertical = 24.dp), Arrangement.spacedBy(14.dp)) {
        T("Drag a person to reach them", 36, weight = 600, lines = 4, lineHeight = 40.sp)
        T(if (app.phony.BuildConfig.PLAY) "Call, message or email anyone by pulling their face to an app." else "Call, WhatsApp or message anyone by pulling their face to an app.", 17, Modifier.padding(bottom = 14.dp), color = C.soft, lines = 9, lineHeight = 25.sp)
        Big("Get started", onClick = onStart)
    }
}

data class Step(val title: String, val text: String, val done: Boolean, /** Phony works without it, so it is not asked for again. */ val extra: Boolean = false, val run: () -> Unit)

@Composable
fun Setup(steps: List<Step>, restricted: Boolean, onAppInfo: () -> Unit, onDone: () -> Unit) = Column(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding().padding(horizontal = 24.dp)) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        T("Set up Phony", 34, Modifier.padding(top = 24.dp, bottom = 14.dp), 600)
        val next = steps.indexOfFirst { !it.done }
        steps.forEachIndexed { i, s ->
            Row(Modifier.padding(vertical = 13.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) { T(s.title, 19, weight = 600, lines = 2); T(s.text, 15, color = C.soft, lines = 15, lineHeight = 21.sp) }
                if (s.done) Box(Modifier.size(44.dp).clip(CircleShape).background(C.wa), Alignment.Center) { Ic(I.check, 24, C.ink, "On") }
                else Small("Turn on", if (i == next) C.on else C.field, if (i == next) C.over else C.on, onClick = s.run)
            }
        }
        if (restricted && next >= 0) {
            T("If Android blocks a step, open App info, tap the menu at the top right and choose Allow restricted settings. Then come back and try again.", 15, Modifier.padding(top = 8.dp), color = C.soft, lines = 15, lineHeight = 21.sp)
            Box(Modifier.tap(onClick = onAppInfo).padding(vertical = 14.dp)) { T("Open App info", 16, weight = 500, underline = true) }
        }
    }
    Big("Go to contacts", Modifier.padding(vertical = 16.dp), if (steps.all { it.done }) C.on else C.field, if (steps.all { it.done }) C.over else C.on, onClick = onDone)
}
