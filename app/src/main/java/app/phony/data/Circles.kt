package app.phony.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.phony.BuildConfig
import app.phony.ui.Act

/** Which circles are on the main screen, from top to bottom. */
object Circles {
    const val MAX = 8
    val START = if (BuildConfig.PLAY) listOf(Act.Phone, Act.Speaker, Act.Message, Act.WhatsApp, Act.Voice, Act.Video, Act.Email) else listOf(Act.Phone, Act.Speaker, Act.WhatsApp, Act.Voice, Act.Video, Act.Message, Act.Email)
    var shown by mutableStateOf(START)
        private set

    fun load() { shown = Repo.prefs.getString("circles", null)?.split(',')?.mapNotNull { n -> Act.entries.firstOrNull { it.name == n } }?.distinct()?.take(MAX)?.takeIf { it.isNotEmpty() } ?: START }
    fun set(l: List<Act>) {
        if (l.isEmpty() || l.size > MAX) return
        shown = l; Repo.prefs.edit().putString("circles", l.joinToString(",") { it.name }).apply()
    }
}
