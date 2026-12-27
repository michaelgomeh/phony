package app.phony.data

import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** The contacts as they were last time, so people are on the screen at once while Android reads the real ones. */
object Snapshot {
    private const val FORM = 1
    private val file get() = File(Repo.app.noBackupFilesDir, "people")

    fun write(l: List<Contact>) = runCatching {
        val tmp = File(file.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            fun s(t: String?) { val b = t?.toByteArray(); o.writeInt(b?.size ?: -1); b?.let(o::write) }
            fun nums(n: List<Num>) { o.writeInt(n.size); n.forEach { s(it.number); s(it.key); s(it.label); o.writeBoolean(it.main) } }
            fun chats(c: List<Chat>) { o.writeInt(c.size); c.forEach { s(it.uri); s(it.mime); s(it.pkg); s(it.key) } }
            o.writeInt(FORM); s(Repo.country); o.writeInt(l.size)
            l.forEach { c -> o.writeLong(c.id); s(c.lookup); s(c.name); o.writeBoolean(c.starred); s(c.photo); s(c.bigPhoto); nums(c.numbers); chats(c.chats); chats(c.videos); nums(c.emails); chats(c.voices); nums(c.places) }
        }
        check(tmp.renameTo(file))
    }.onFailure { Log.e("Phony", "keep people", it) }

    /** Null when there is none, or when it was made for another country's numbers. */
    fun read(): List<Contact>? = file.takeIf { it.exists() }?.let { f ->
        runCatching {
            DataInputStream(f.inputStream().buffered()).use { i ->
                fun so(): String? { val n = i.readInt(); return if (n < 0) null else ByteArray(n).also(i::readFully).decodeToString() }
                fun s() = so()!!
                fun nums() = List(i.readInt()) { Num(s(), s(), s(), i.readBoolean()) }
                fun chats() = List(i.readInt()) { Chat(s(), s(), s(), s()) }
                if (i.readInt() != FORM || s() != Repo.country) null
                else List(i.readInt()) { Contact(i.readLong(), s(), s(), i.readBoolean(), so(), so(), nums(), chats(), chats(), nums(), chats(), nums()) }
            }
        }.onFailure { Log.e("Phony", "kept people", it) }.getOrNull()
    }
    fun forget() { file.delete() }
}
