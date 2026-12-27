package app.phony.call

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.ContactsContract
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager.LayoutParams
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.phony.MainActivity
import app.phony.data.Actions
import app.phony.data.Num
import app.phony.data.Person
import app.phony.data.Repo
import app.phony.ui.Act
import app.phony.ui.AfterStrip
import kotlinx.coroutines.delay

/** The call that just ended. [seconds] is 0 when nobody answered. */
data class Ended(val number: String, val seconds: Long)

/** The strip at the bottom after a call. The rest of the screen stays usable, and a touch there closes it. */
class AfterActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT); window.setGravity(Gravity.BOTTOM)
        window.addFlags(LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
        // Reaches the bottom edge, behind the navigation buttons.
        window.addFlags(LayoutParams.FLAG_LAYOUT_IN_SCREEN); androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        if (android.os.Build.VERSION.SDK_INT >= 30) window.attributes = window.attributes.apply { fitInsetsTypes = 0 }
        show()
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); show() }
    private fun show() {
        val n = intent.getStringExtra("number") ?: return finish()
        val secs = intent.getLongExtra("seconds", 0)
        setContent {
            val contacts by Repo.contacts.collectAsState()
            val p = androidx.compose.runtime.remember(contacts) { Person(Repo.byNumber(n), n) }
            LaunchedEffect(n, secs) { delay(12_000); finish() }
            fun run(a: Act) { Actions.run(this, p, a, p.numbers.firstOrNull { it.key == Repo.key(n) } ?: Num(n, Repo.key(n), "")); finish() }
            AfterStrip(p, secs, { run(Act.WhatsApp) }, { run(Act.Phone) }, {
                startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE).putExtra(ContactsContract.Intents.Insert.PHONE, n).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish()
            }, ::finish)
        }
    }
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.action == MotionEvent.ACTION_OUTSIDE) finish(); return super.onTouchEvent(e) }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) finish() }

    companion object {
        fun open(c: Context, e: Ended) {
            // Nothing about the call is shown over a locked screen.
            if (c.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
            runCatching { c.startActivity(Intent(c, AfterActivity::class.java).putExtra("number", e.number).putExtra("seconds", e.seconds).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)) }.onFailure { Log.e("Phony", "after call", it) }
        }
    }
}
