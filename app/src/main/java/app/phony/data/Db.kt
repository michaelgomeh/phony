package app.phony.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.provider.CallLog.Calls
import android.util.Log
import app.phony.BuildConfig

/** Matches the text anywhere, with the wildcard signs taken literally. */
fun like(q: String) = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

data class CallRow(val number: String, val key: String, val type: Int, val date: Long, val seconds: Long, val pkg: String?)

/** One chat message, or a note such as "Chat opened from Phony". */
data class ChatRow(val app: String, val chat: String, val key: String?, val text: String, val mine: Boolean, val date: Long, val source: String)

/**
 * Phony's own copy of history. Android keeps only the latest calls, and WhatsApp shares nothing,
 * so both are saved here for good.
 */
class Db(c: Context) : SQLiteOpenHelper(c, "history.db", null, 1) {
    override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE calls(num TEXT NOT NULL, k TEXT NOT NULL, type INTEGER NOT NULL, date INTEGER NOT NULL, secs INTEGER NOT NULL, pkg TEXT, PRIMARY KEY(date, num))")
        d.execSQL("CREATE INDEX calls_k ON calls(k, date)")
        d.execSQL("CREATE TABLE chats(id INTEGER PRIMARY KEY, app TEXT NOT NULL, chat TEXT NOT NULL, k TEXT, text TEXT NOT NULL, mine INTEGER NOT NULL, date INTEGER NOT NULL, src TEXT NOT NULL, UNIQUE(app, chat, date, text, mine))")
        d.execSQL("CREATE INDEX chats_k ON chats(k, date)")
        d.execSQL("CREATE INDEX chats_chat ON chats(chat, date)")
    }
    override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) = Unit

    fun copyCallLog(c: Context) {
        // Read a little further back than the newest saved call, since calls are logged when they end.
        val from = readableDatabase.rawQuery("SELECT MAX(date) FROM calls", null).use { if (it.moveToFirst()) minOf(it.getLong(0), System.currentTimeMillis()) - 7 * 86_400_000L else 0 }
            // Calls from before the history was deleted stay deleted.
            .coerceAtLeast(Repo.prefs.getLong("cleared", 0))
        val have = HashSet<List<Any?>>()
        readableDatabase.rawQuery("SELECT num, type, date, secs, pkg FROM calls WHERE date > ?", arrayOf("$from")).use { while (it.moveToNext()) have += listOf(it.str(0), it.getInt(1), it.getLong(2), it.getLong(3), it.getString(4)) }
        val rows = ArrayList<ContentValues>()
        c.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls.NUMBER, Calls.TYPE, Calls.DATE, Calls.DURATION, Calls.PHONE_ACCOUNT_COMPONENT_NAME, Calls.NUMBER_PRESENTATION),
            "${Calls.DATE} > ?", arrayOf(from.toString()), null)?.use { q ->
            while (q.moveToNext()) {
                if (q.getInt(1) == Calls.VOICEMAIL_TYPE) continue
                val n = if (q.getInt(5) == Calls.PRESENTATION_ALLOWED) q.str(0) else ""
                // Most were copied before, and writing them again would only cost battery.
                if (listOf(n, q.getInt(1), q.getLong(2), q.getLong(3), q.getString(4)?.substringBefore('/')) in have) continue
                rows += ContentValues().apply {
                    put("num", n); put("k", if (n.isBlank()) "" else Repo.key(n)); put("type", q.getInt(1)); put("date", q.getLong(2)); put("secs", q.getLong(3))
                    put("pkg", q.getString(4)?.substringBefore('/'))
                }
            }
        }
        bulk("calls", rows, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Works out every number's key again, after the country turned out to be another one. */
    fun rekey() {
        val d = writableDatabase; val nums = d.rawQuery("SELECT DISTINCT num, k FROM calls WHERE num <> ''", null).use { q -> buildList { while (q.moveToNext()) add(q.str(0) to q.str(1)) } }
        d.beginTransaction()
        try { nums.forEach { (n, k) -> val now = Repo.key(n); if (now != k) d.execSQL("UPDATE calls SET k = ? WHERE num = ?", arrayOf(now, n)) }; d.setTransactionSuccessful() } finally { d.endTransaction() }
    }

    fun calls(keys: Collection<String>?, limit: Int = 100_000): List<CallRow> {
        if (BuildConfig.PLAY && !Repo.canCalls) return emptyList()
        val where = keys?.let { "WHERE k IN (${it.joinToString(",") { "?" }})" } ?: ""
        return readableDatabase.rawQuery("SELECT num, k, type, date, secs, pkg FROM calls $where ORDER BY date DESC LIMIT $limit", keys?.toTypedArray()).use { q ->
            buildList { while (q.moveToNext()) add(CallRow(q.str(0), q.str(1), q.getInt(2), q.getLong(3), q.getLong(4), q.getString(5))) }
        }
    }

    /** Deletes everything Phony saved. Android's own call log is not touched. */
    fun forgetAll() {
        Repo.prefs.edit().putLong("cleared", System.currentTimeMillis()).apply()
        writableDatabase.run { delete("calls", null, null); delete("chats", null, null); execSQL("VACUUM") }
    }

    fun forgetCalls(keys: Collection<String>) { writableDatabase.delete("calls", "k IN (${keys.joinToString(",") { "?" }})", keys.toTypedArray()) }

    fun addChats(rows: List<ChatRow>): Int = bulk("chats", rows.map { r ->
        ContentValues().apply { put("app", r.app); put("chat", r.chat); put("k", r.key); put("text", r.text); put("mine", if (r.mine) 1 else 0); put("date", r.date); put("src", r.source) }
    }, SQLiteDatabase.CONFLICT_IGNORE)

    /** The latest messages that came in with a notification, for Recents. */
    fun received(since: Long): List<ChatRow> = readableDatabase.rawQuery("SELECT app, chat, k, text, mine, date, src FROM chats WHERE src = ? AND mine = 0 AND date > ? ORDER BY date DESC LIMIT 3000", arrayOf(History.LIVE, "$since")).use { c ->
        buildList { while (c.moveToNext()) add(ChatRow(c.str(0), c.str(1), c.getString(2), c.str(3), c.getInt(4) != 0, c.getLong(5), c.str(6))) }
    }

    /** Chat rows that belong to any of these numbers, or were saved under this name when no number was known. */
    fun chats(keys: Collection<String>, name: String?): List<ChatRow> {
        val marks = keys.joinToString(",") { "?" }
        val args = keys + listOfNotNull(name)
        val q = "SELECT app, chat, k, text, mine, date, src FROM chats WHERE k IN ($marks)" + (if (name != null) " OR (k IS NULL AND chat = ?)" else "") + " ORDER BY date DESC, id DESC"
        return readableDatabase.rawQuery(q, args.toTypedArray()).use { c ->
            buildList { while (c.moveToNext()) add(ChatRow(c.str(0), c.str(1), c.getString(2), c.str(3), c.getInt(4) != 0, c.getLong(5), c.str(6))) }
        }
    }

    /** Saved chat messages that contain these words, newest first. */
    fun find(q: String, limit: Int = 60): List<ChatRow> = readableDatabase.rawQuery("SELECT app, chat, k, text, mine, date, src FROM chats WHERE src <> ? AND text LIKE ? ESCAPE '\\' ORDER BY date DESC LIMIT $limit", arrayOf(History.OPENED, like(q))).use { c ->
        buildList { while (c.moveToNext()) add(ChatRow(c.str(0), c.str(1), c.getString(2), c.str(3), c.getInt(4) != 0, c.getLong(5), c.str(6))) }
    }

    private fun bulk(table: String, rows: List<ContentValues>, conflict: Int): Int {
        if (rows.isEmpty()) return 0
        val d = writableDatabase; var n = 0
        d.beginTransaction()
        try { rows.forEach { if (d.insertWithOnConflict(table, null, it, conflict) != -1L) n++ }; d.setTransactionSuccessful() }
        catch (e: Exception) { Log.e("Phony", table, e); throw e } finally { d.endTransaction() }
        return n
    }
}
