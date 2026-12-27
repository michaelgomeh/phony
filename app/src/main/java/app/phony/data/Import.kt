package app.phony.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.zip.ZipInputStream

/** Reads the file that WhatsApp makes with Export chat. This is the only way to get older chats. */
object Import {
    data class Line(val at: LocalDateTime, val sender: String, val text: String)
    class Chat(val name: String?, val lines: List<Line>) { val senders = lines.map { it.sender }.distinct() }

    private val head = Regex("""^\[?(\d{1,4})[./-](\d{1,2})[./-](\d{1,4}),?\s+(\d{1,2})[:.](\d{2})(?:[:.](\d{2}))?\s*([AaPp]\.?\s?[Mm]\.?)?\]?\s*(?:-\s)?(.*)$""")
    private val junk = "\u200e\u200f\u202a\u202b\u202c\u2068\u2069"

    fun parse(text: String, monthFirst: Boolean = Locale.getDefault().country == "US"): List<Line> {
        data class Raw(val a: Int, val b: Int, val c: Int, val h: Int, val m: Int, val s: Int, val rest: String, val more: StringBuilder = StringBuilder())
        val raw = ArrayList<Raw>()
        text.lineSequence().forEach { l0 ->
            val l = l0.filterNot { it in junk }.replace('\u202f', ' ').replace('\u00a0', ' ').trimEnd('\r')
            val g = head.find(l)?.groupValues
            if (g == null) raw.lastOrNull()?.more?.append('\n')?.append(l)
            else {
                var h = g[4].toInt()
                if (g[7].isNotEmpty()) h = h % 12 + if (g[7][0].lowercaseChar() == 'p') 12 else 0
                raw += Raw(g[1].toInt(), g[2].toInt(), g[3].toInt(), h, g[5].toInt(), g[6].toIntOrNull() ?: 0, g[8])
            }
        }
        // The file does not say whether day or month is first, so look for a number above 12.
        val mFirst = when { raw.any { it.a in 13..31 } -> false; raw.any { it.b > 12 } -> true; else -> monthFirst }
        return raw.mapNotNull { r ->
            val sender = r.rest.substringBefore(": ", "").trim()
            if (sender.isEmpty() || sender.length > 80) return@mapNotNull null // Notices such as "Messages are end-to-end encrypted".
            val body = (r.rest.substringAfter(": ") + r.more).trim()
            if (body.isEmpty()) return@mapNotNull null
            val (y, mo, d) = if (r.a > 31) Triple(r.a, r.b, r.c) else Triple(if (r.c < 100) 2000 + r.c else r.c, if (mFirst) r.a else r.b, if (mFirst) r.b else r.a)
            runCatching { Line(LocalDateTime.of(y, mo, d, r.h, r.m, r.s), sender, body) }.getOrNull()
        }
    }

    fun read(c: Context, uris: List<Uri>): Chat? {
        for (u in uris) {
            val file = runCatching { c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: u.lastPathSegment.orEmpty()
            val bytes = c.contentResolver.openInputStream(u)?.use { it.readBytes() } ?: continue
            val (name, text) = if (bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) unzip(bytes) ?: continue else file to bytes.decodeToString()
            val lines = parse(text)
            if (lines.isNotEmpty()) return Chat(nameFrom(if (name == "_chat.txt") file else name), lines)
        }
        return null
    }

    private fun unzip(b: ByteArray): Pair<String, String>? = ZipInputStream(b.inputStream()).use { z ->
        generateSequence { z.nextEntry }.firstOrNull { it.name.endsWith(".txt") }?.let { it.name.substringAfterLast('/') to z.readBytes().decodeToString() }
    }

    /** "WhatsApp Chat with Maya Stern.txt" gives "Maya Stern". */
    fun nameFrom(file: String): String? = Regex("""^WhatsApp Chat(?: with| -)\s+(.+?)(?:\.(?:txt|zip))?$""", RegexOption.IGNORE_CASE).find(file)?.groupValues?.get(1)?.trim()

    /** Who the chat is with, if it is one of the saved contacts. */
    fun match(chat: Chat): Contact? {
        val names = listOfNotNull(chat.name) + chat.senders
        return names.firstNotNullOfOrNull { n -> Repo.contacts.value?.firstOrNull { it.name.equals(n, true) } ?: Repo.byNumber(n.takeIf { s -> s.count { it.isDigit() } > 5 && s.none { it.isLetter() } }) }
    }

    fun save(chat: Chat, p: Person): Int {
        val key = p.numbers.firstOrNull { n -> p.contact?.chats?.any { it.key == n.key } == true }?.key ?: p.numbers.firstOrNull()?.key ?: return 0
        val them = chat.senders.firstOrNull { it.equals(p.name, true) || it.equals(chat.name, true) || Repo.key(it) == key }
        val rows = chat.lines.map { l ->
            ChatRow("wa", p.name, key, l.text, if (them != null) l.sender != them else false, l.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), History.IMPORT)
        }
        return Repo.db.addChats(rows).also { Repo.historyTick.value++ }
    }
}
