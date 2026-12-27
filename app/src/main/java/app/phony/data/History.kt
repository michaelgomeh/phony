package app.phony.data

import android.net.Uri
import android.provider.CallLog.Calls
import android.provider.Telephony.Sms
import android.util.Log
import app.phony.ui.Act
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs

/** One line on a person's page. */
data class Event(val kind: Act, val what: String, val sub: String, val date: Long, val missed: Boolean = false)

/** A message found by searching. */
data class Hit(val person: Person, val kind: Act, val text: String, val date: Long)

object History {
    const val RCS_GOOGLE = "com.google.android.apps.messaging"
    const val RCS_SAMSUNG = "com.samsung.android.messaging"
    const val OPENED = "opened"
    const val IMPORT = "import"
    const val LIVE = "live"
    const val CALL = "call"

    fun load(p: Person): List<Event> {
        val keys = p.numbers.map { it.key }.distinct()
        if (keys.isEmpty()) return emptyList()
        val sms = if (Repo.canSms) runCatching { texts(keys.toSet(), p) }.onFailure { Log.e("Phony", "texts", it) }.getOrDefault(emptyList()) else emptyList()
        return merge(p, Repo.db.calls(keys), sms, Repo.db.chats(keys, p.contact?.name))
    }

    fun merge(p: Person, calls: List<CallRow>, sms: List<Event>, chats: List<ChatRow>): List<Event> {
        val out = ArrayList<Event>(sms)
        calls.mapTo(out) { callEvent(it) }
        val who = p.contact?.first
        // A message can arrive twice: once live and once in an imported chat, or as both a text and a notification.
        val seen = HashMap<String, MutableList<Long>>()
        fun fresh(app: String, text: String, date: Long) = seen["$app|$text"]?.any { abs(it - date) < 90_000 } != true
        sms.forEach { seen.getOrPut("sms|${it.what}") { ArrayList() } += it.date }
        val (imported, live) = chats.partition { it.source == IMPORT }
        imported.forEach { seen.getOrPut("wa|${it.text}") { ArrayList() } += it.date }
        imported.mapTo(out) { chatEvent(it, who) }
        live.filter { it.source != LIVE || fresh(if (it.app == "sms") "sms" else "wa", it.text, it.date) }.mapTo(out) { chatEvent(it, who) }
        return out.sortedByDescending { it.date }
    }

    /** Texts and saved WhatsApp messages that contain [q]. */
    fun find(q: String): List<Hit> {
        val t = q.trim(); if (t.length < 2) return emptyList()
        val out = ArrayList<Hit>()
        Repo.db.find(t).mapNotNullTo(out) { r ->
            val c = Repo.byNumber(r.key) ?: Repo.contacts.value?.firstOrNull { it.name == r.chat }
            if (c == null && r.key == null) null else Hit(Person(c, r.key), if (r.app == "sms") Act.Message else Act.WhatsApp, r.text, r.date)
        }
        if (Repo.canSms) runCatching {
            Repo.app.contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.BODY, Sms.DATE), "${Sms.BODY} LIKE ? ESCAPE '\\' AND ${Sms.TYPE}<>${Sms.MESSAGE_TYPE_DRAFT}", arrayOf(like(t)), "${Sms.DATE} DESC")?.use { c ->
                var n = 0
                while (c.moveToNext() && n++ < 60) c.str(0).takeIf { it.isNotBlank() }?.let { a -> out += Hit(Person(Repo.byNumber(a), a), Act.Message, c.str(1), c.getLong(2)) }
            }
        }.onFailure { Log.e("Phony", "find", it) }
        return out.distinctBy { "${it.kind}|${it.text}|${it.date / 90_000}" }.sortedByDescending { it.date }
    }

    /** The latest message received from each person on each day: WhatsApp from notifications, and texts. */
    fun talks(now: Long = System.currentTimeMillis()): List<Recent> {
        val since = now - 60 * 86_400_000L
        val names = Repo.contacts.value.orEmpty().groupBy { it.name }
        val all = Repo.db.received(since).mapTo(ArrayList()) { r ->
            val c = Repo.byNumber(r.key) ?: names[r.chat]?.singleOrNull()
            Recent(Person(c, r.key, if (c == null && r.key == null) r.chat else null), 0, r.date, 1, null, Note(if (r.app == "sms") Act.Message else Act.WhatsApp, r.text))
        }
        if (Repo.canSms) {
            runCatching {
                Repo.app.contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.BODY, Sms.DATE), "${Sms.DATE} > ? AND ${Sms.TYPE} = ${Sms.MESSAGE_TYPE_INBOX}", arrayOf("$since"), "${Sms.DATE} DESC")?.use { q ->
                    var n = 0
                    while (q.moveToNext() && n++ < 2000) q.str(0).takeIf { it.isNotBlank() }?.let { a -> all += Recent(Person(Repo.byNumber(a), a), 0, q.getLong(2), 1, null, Note(Act.Message, q.str(1))) }
                }
            }.onFailure { Log.e("Phony", "latest texts", it) }
            runCatching {
                Repo.app.contentResolver.query(Uri.parse("content://mms"), arrayOf("_id", "date"), "msg_box = 1 AND date > ${since / 1000}", null, "date DESC")?.use { q ->
                    var n = 0
                    while (q.moveToNext() && n++ < 40) { val (from, text) = pictures.getOrPut(q.getLong(0)) { mmsFrom(q.getLong(0)) to mmsText(q.getLong(0)) }
                        if (from != null) all += Recent(Person(Repo.byNumber(from), from), 0, q.getLong(1) * 1000, 1, null, Note(Act.Message, text)) }
                }
            }.onFailure { Log.e("Phony", "latest mms", it) }
        }
        return all.sortedByDescending { it.date }.distinctBy { r -> "${r.note?.act}|${r.person.contact?.id ?: r.person.number?.let(Repo::key) ?: r.person.name}|${dayOf(r.date)}" }
    }
    private val pictures = java.util.concurrent.ConcurrentHashMap<Long, Pair<String?, String>>()
    private fun mmsFrom(id: Long): String? = Repo.app.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address"), "type=137", null, null)?.use { q ->
        buildList { while (q.moveToNext()) add(q.str(0)) }.filter { it.isNotBlank() && it != "insert-address-token" }.distinct().singleOrNull()
    }
    fun noteLine(r: Recent): String = "${if (r.note?.act == Act.Message) "Message" else "WhatsApp"}, " + when (val d = day(r.date)) { "Today" -> time(r.date); "Yesterday" -> "yesterday"; else -> d }

    /** The part of a message around the words that were searched for. */
    fun around(text: String, q: String): String {
        val s = text.replace(Regex("\\s+"), " "); val i = s.indexOf(q.trim(), ignoreCase = true)
        return if (i <= 14) s else "…" + s.substring(s.indexOf(' ', i - 14).let { if (it in 0 until i) it + 1 else i - 10 })
    }

    fun callEvent(c: CallRow): Event {
        val wa = c.pkg == Repo.WA || c.pkg == Repo.WAB
        val label = if (wa) "WhatsApp call" else "call"
        val len = duration(c.seconds)
        val k = if (wa) Act.WhatsApp else Act.Phone
        return when (c.type) {
            Calls.OUTGOING_TYPE -> Event(k, "Outgoing $label", if (c.seconds > 0) len else "No answer", c.date)
            Calls.INCOMING_TYPE, Calls.ANSWERED_EXTERNALLY_TYPE -> Event(k, "Incoming $label", len, c.date)
            Calls.REJECTED_TYPE -> Event(k, "Declined $label", "You declined", c.date, true)
            Calls.BLOCKED_TYPE -> Event(k, "Blocked $label", "Number is blocked", c.date, true)
            else -> Event(k, "Missed $label", "No answer", c.date, true)
        }
    }

    private fun chatEvent(r: ChatRow, who: String?): Event {
        val k = if (r.app == "sms") Act.Message else Act.WhatsApp
        val sub = when {
            r.source == OPENED || r.source == CALL -> "WhatsApp"
            r.app == "sms" -> if (r.mine) "Message from you" else who?.let { "Message from $it" } ?: "Message received"
            r.mine -> "WhatsApp from you"
            else -> who?.let { "WhatsApp from $it" } ?: "WhatsApp received"
        }
        return Event(k, r.text, sub, r.date)
    }

    private class Sender { val ids = ArrayList<Long>(); val threads = HashSet<Long>() }
    @Volatile private var senders: Map<String, Sender>? = null
    fun newTexts() { senders = null }

    private fun texts(keys: Set<String>, p: Person): List<Event> {
        val who = p.contact?.first
        val out = ArrayList<Event>(); val threads = HashSet<Long>()
        val r = Repo.app.contentResolver
        fun event(mine: Boolean, body: String, date: Long) = Event(Act.Message, body, if (mine) "Message from you" else who?.let { "Message from $it" } ?: "Message received", date)
        // Senders are stored as typed, so match on the normalized number, not in SQL.
        // Reading all of them takes a while with years of texts, so the result is kept until something changes.
        val all = senders ?: HashMap<String, Sender>().also { m ->
            r.query(Sms.CONTENT_URI, arrayOf(Sms._ID, Sms.ADDRESS, Sms.THREAD_ID), null, null, null)?.use { q ->
                while (q.moveToNext()) m.getOrPut(Repo.key(q.str(1))) { Sender() }.let { it.ids += q.getLong(0); it.threads += q.getLong(2) }
            }
            senders = m
        }
        val ids = keys.flatMap { k -> all[k]?.let { threads += it.threads; it.ids }.orEmpty() }
        ids.chunked(500).forEach { part ->
            r.query(Sms.CONTENT_URI, arrayOf(Sms.BODY, Sms.TYPE, Sms.DATE), "${Sms._ID} IN (${part.joinToString(",")})", null, null)?.use { q ->
                while (q.moveToNext()) if (q.getInt(1) != Sms.MESSAGE_TYPE_DRAFT) out += event(q.getInt(1) != Sms.MESSAGE_TYPE_INBOX, q.str(0), q.getLong(2))
            }
        }
        if (threads.isNotEmpty()) runCatching {
            r.query(Uri.parse("content://mms"), arrayOf("_id", "date", "msg_box"), "thread_id IN (${threads.joinToString(",")}) AND msg_box IN (1,2)", null, "date DESC")?.use { q ->
                var n = 0
                while (q.moveToNext() && n++ < 500) out += event(q.getInt(2) == 2, mmsText(q.getLong(0)), q.getLong(1) * 1000)
            }
        }.onFailure { Log.e("Phony", "mms", it) }
        return out
    }

    private fun mmsText(id: Long): String {
        var text = ""; var kind = "Picture message"
        Repo.app.contentResolver.query(Uri.parse("content://mms/$id/part"), arrayOf("ct", "text"), null, null, null)?.use { q ->
            while (q.moveToNext()) when {
                q.str(0) == "text/plain" -> text += q.str(1)
                q.str(0).startsWith("image/") -> kind = "Photo"
                q.str(0).startsWith("video/") -> kind = "Video"
                q.str(0).startsWith("audio/") -> kind = "Audio"
            }
        }
        return text.ifBlank { kind }
    }

    fun duration(s: Long) = when { s < 60 -> "$s sec"; s < 3600 -> "${(s + 30) / 60} min"; else -> "${s / 3600} h ${s % 3600 / 60} min" }

    fun time(ms: Long): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).let { f ->
        val z = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        if (android.text.format.DateFormat.is24HourFormat(Repo.app)) "%02d:%02d".format(z.hour, z.minute) else z.format(f)
    }

    fun day(ms: Long, today: LocalDate = LocalDate.now()): String {
        val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
        val ago = today.toEpochDay() - d.toEpochDay()
        return when {
            ago == 0L -> "Today"
            ago == 1L -> "Yesterday"
            ago in 2..6 -> d.format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()))
            d.year == today.year -> d.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault()))
            else -> d.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault()))
        }
    }

    fun recentLine(r: Recent): String {
        val w = when (r.type) {
            Calls.OUTGOING_TYPE -> "Outgoing"; Calls.INCOMING_TYPE, Calls.ANSWERED_EXTERNALLY_TYPE -> "Incoming"
            Calls.REJECTED_TYPE -> "Declined"; Calls.BLOCKED_TYPE -> "Blocked"; else -> "Missed"
        }
        val n = when (r.count) { 1 -> ""; 2 -> " twice"; else -> " ${r.count} times" }
        val d = day(r.date)
        return "$w$n, " + when (d) { "Today" -> time(r.date); "Yesterday" -> "yesterday"; else -> d }
    }
    fun isMissed(type: Int) = type != Calls.OUTGOING_TYPE && type != Calls.INCOMING_TYPE && type != Calls.ANSWERED_EXTERNALLY_TYPE
}
