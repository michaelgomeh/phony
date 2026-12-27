package app.phony.call

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.phony.data.Actions
import app.phony.data.Num
import app.phony.data.Person
import app.phony.data.Repo
import app.phony.ui.Act
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Has no screen: runs a notification's button or a home screen icon. Not open to other apps. */
class ReachActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val n = intent.getStringExtra("number"); val a = Act.entries.firstOrNull { it.name == intent.getStringExtra("act") }; val lookup = intent.getStringExtra("lookup")
        if (n == null || a == null || savedInstanceState != null) { finish(); return }
        lifecycleScope.launch {
            // An icon can start the app cold. Names and WhatsApp rows come from the contact.
            if (Repo.contacts.value == null && Repo.canContacts) withContext(Dispatchers.IO) { runCatching { Repo.loadContacts() }.getOrNull() }?.let { Repo.contacts.value = it }
            val p = Person(Repo.contacts.value?.firstOrNull { !lookup.isNullOrEmpty() && it.lookup == lookup } ?: Repo.byNumber(n), n)
            val key = intent.getStringExtra("key") ?: Repo.key(n)
            Actions.run(this@ReachActivity, p, a, Num(n, key, ""))
            if (lookup == null) Repo.scope.launch(Dispatchers.IO) { runCatching { Missed.seen(key) } }
            finish()
        }
    }
}
