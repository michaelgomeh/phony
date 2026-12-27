package app.phony.data

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.Log
import app.phony.call.ReachActivity
import app.phony.ui.Act
import app.phony.ui.shortcutBitmap

/** One-tap icons for a person and a way to reach them. */
object Shortcuts {
    private val sm get() = Repo.app.getSystemService(ShortcutManager::class.java)

    private fun info(p: Person, a: Act, n: Num, id: String): ShortcutInfo {
        val i = Intent(Repo.app, ReachActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("act", a.name).putExtra("number", n.number).putExtra("key", n.key).putExtra("lookup", p.contact?.lookup.orEmpty())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return ShortcutInfo.Builder(Repo.app, id).setShortLabel(if (a == Act.Phone) p.first else "${p.first}, ${a.button}").setLongLabel("${a.verb} ${p.first}").setIcon(Icon.createWithAdaptiveBitmap(shortcutBitmap(p, a))).setIntent(i).build()
    }

    /** Asks the home screen to add an icon. Returns false when it can't. */
    fun pin(p: Person, a: Act, n: Num): Boolean = sm.isRequestPinShortcutSupported && runCatching {
        sm.requestPinShortcut(info(p, a, n, "${a.name}:${p.contact?.lookup ?: ""}:${n.key}"), null)
    }.onFailure { Log.e("Phony", "pin", it) }.getOrDefault(false)

    /** Holding Phony's own icon offers to call the first favorites. */
    private var last: List<Pair<Person, Num>>? = null
    fun refresh(c: List<Contact>) {
        runCatching {
            val top = c.asSequence().filter { it.starred }.mapNotNull { x -> val p = Person(x, null); Actions.settled(p, Act.Phone)?.let { p to it } }.take(minOf(4, sm.maxShortcutCountPerActivity)).toList()
            // Drawing the icons takes work, so only when they would change.
            if (top == last) return
            sm.dynamicShortcuts = top.mapIndexed { i, (p, n) -> info(p, Act.Phone, n, "fav$i") }
            last = top
        }.onFailure { Log.e("Phony", "shortcuts", it) }
    }
}
