package app.phony.call

import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phony.MainActivity
import app.phony.data.Actions
import app.phony.data.Repo
import app.phony.ui.Act
import app.phony.ui.CallActs
import app.phony.ui.CallScreen
import kotlinx.coroutines.delay

class CallActivity : ComponentActivity() {
    private var near: PowerManager.WakeLock? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) near = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "phony:call")
        handle(intent)
        setContent {
            val lines by Calls.lines.collectAsStateWithLifecycle()
            val audio by Calls.audio.collectAsStateWithLifecycle()
            // Keep the last call on screen for a moment, so "Call ended" can be read.
            var shown by remember { mutableStateOf(lines) }
            LaunchedEffect(lines) {
                if (lines.isNotEmpty()) shown = lines
                else { shown = shown.map { if (it.ended == null) it.copy(state = Call.STATE_DISCONNECTED, ended = "Call ended") else it }; delay(900); Calls.ended?.let { Calls.ended = null; AfterActivity.open(this@CallActivity, it) }; finishAndRemoveTask() }
            }
            val ear = audio.route == CallAudioState.ROUTE_EARPIECE && lines.any { it.live || it.state == Call.STATE_DIALING } && lines.none { it.ringing }
            LaunchedEffect(ear) { proximity(ear) }
            CallScreen(shown, audio, acts)
        }
    }

    private val acts = object : CallActs {
        override fun answer(id: Int) = Calls.answer(id)
        override fun decline(id: Int, text: String?) = Calls.decline(id, text)
        override fun end(id: Int) = Calls.end(id)
        override fun hold(id: Int, on: Boolean) = Calls.hold(id, on)
        override fun swap(live: Int?, held: Int) = Calls.swap(live, held)
        override fun merge(id: Int) = Calls.merge(id)
        override fun mute(on: Boolean) = Calls.mute(on)
        override fun route(r: Int) = Calls.route(r)
        override fun tone(id: Int, k: Char) = Calls.tone(id, k)
        override fun toneEnd(id: Int) = Calls.toneEnd(id)
        override fun goOn(id: Int, yes: Boolean) { Calls.goOn(id, yes); Calls.service?.waitDone(id) }
        override fun sim(id: Int, s: Sim, keep: Boolean) = Calls.sim(id, s.handle, keep)
        override fun add() = startActivity(Intent(this@CallActivity, MainActivity::class.java).setAction(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        override fun message(l: Line) { l.person.numbers.firstOrNull()?.let { n -> Actions.run(this@CallActivity, l.person, Act.Message, l.person.number?.let { x -> n.copy(number = x, key = Repo.key(x)) } ?: n) } }
    }

    private fun handle(i: Intent) { if (i.action == CallService.ANSWER) Calls.answer(i.getIntExtra("id", -1)) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handle(i) }
    private fun proximity(on: Boolean) { near?.let { if (on && !it.isHeld) it.acquire(4 * 3_600_000L) else if (!on && it.isHeld) it.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) } }
    override fun onStart() { super.onStart(); Calls.screenUp = true }
    override fun onStop() { super.onStop(); Calls.screenUp = false }
    override fun onDestroy() { proximity(false); super.onDestroy() }
}
