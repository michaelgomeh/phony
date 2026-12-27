package app.phony.data

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.PhoneLookup
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import app.phony.BuildConfig
import app.phony.ui.forgetPhotos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class Num(val number: String, val key: String, val label: String, val main: Boolean = false)

/** A chat row that WhatsApp adds to a contact. Opening [uri] opens that chat. */
data class Chat(val uri: String, val mime: String, val pkg: String, val key: String)

data class Contact(
    val id: Long, val lookup: String, val name: String, val starred: Boolean = false, val photo: String? = null, val bigPhoto: String? = null,
    val numbers: List<Num> = emptyList(), val chats: List<Chat> = emptyList(),
    /** WhatsApp call rows, and email and home addresses in the same form as numbers. */
    val videos: List<Chat> = emptyList(), val emails: List<Num> = emptyList(), val voices: List<Chat> = emptyList(), val places: List<Num> = emptyList(),
) {
    val first get() = name.substringBefore(' ')
    /** What the search box and the keypad compare with, worked out once. */
    val plain by lazy { name.lowercase() }
    val words by lazy { plain.split(' ') }
    val spelled by lazy { words.map { w -> w.map { if (it in 'a'..'z') T9[it - 'a'] else it }.joinToString("") } }
    val digits by lazy { numbers.map { it.number.filter(Char::isDigit) } }
}
private const val T9 = "22233344455566677778889999"

/** Who a drag, a call or a history page is about: a saved contact, or just a number. */
data class Person(val contact: Contact?, val number: String?, /** A name to show when there is no contact. */ val label: String? = null) {
    val name get() = contact?.name ?: label ?: number?.let(::pretty) ?: "Private number"
    val first get() = contact?.first ?: name
    val numbers get() = contact?.numbers ?: listOfNotNull(number?.let { Num(it, Repo.key(it), "") })
}

/** A received message in Recents. */
data class Note(val act: app.phony.ui.Act, val text: String)

/** Calls in a row with one person, or the latest message from them that day. */
data class Recent(val person: Person, val type: Int, val date: Long, val count: Int, val pkg: String?, val note: Note? = null)

fun pretty(n: String): String = PhoneNumberUtils.formatNumber(n, Repo.country) ?: n

object Repo {
    lateinit var app: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val contacts = MutableStateFlow<List<Contact>?>(null)
    val recents = MutableStateFlow<List<Recent>>(emptyList())
    /** Goes up whenever stored history may have changed. */
    val historyTick = MutableStateFlow(0)
    val db by lazy { Db(app) }
    var country = "US"
    private val keys = ConcurrentHashMap<String, String>()
    private val lock = Mutex()
    private var watchPeople = false
    private var watchCalls = false
    private var job: Job? = null

    fun init(c: Context) {
        app = c.applicationContext
        findCountry()
    }

    /** Right after a restart the SIM is not read yet, so the country found last time is used until it is. Returns true when it changed. */
    fun findCountry(): Boolean {
        val t = app.getSystemService(TelephonyManager::class.java); val kept = prefs.getString("country", null)
        val sim = listOf(t?.simCountryIso, t?.networkCountryIso).firstOrNull { !it.isNullOrBlank() }?.uppercase()
        val now = sim ?: kept ?: Locale.getDefault().country.uppercase().ifBlank { "US" }
        if (sim != null && sim != kept) prefs.edit().putString("country", sim).apply()
        if (now == country) return false
        country = now; keys.clear(); return true
    }

    fun can(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val canContacts get() = can(Manifest.permission.READ_CONTACTS)
    /** On Google Play, only the current phone app may use the call log. */
    val canCalls get() = can(Manifest.permission.READ_CALL_LOG) && (!BuildConfig.PLAY || isPhoneApp)
    val canSms get() = !BuildConfig.PLAY && can(Manifest.permission.READ_SMS)
    val isPhoneApp get() = app.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_DIALER) == true

    /** The same number written in different ways gets the same key. */
    fun key(n: String): String = keys.getOrPut(n) {
        if (n.any { it.isLetter() }) n.trim().lowercase()
        else PhoneNumberUtils.formatNumberToE164(n, country) ?: PhoneNumberUtils.normalizeNumber(n).ifEmpty { n.trim() }
    }

    fun byNumber(n: String?): Contact? = n?.takeIf { it.isNotBlank() }?.let { val k = key(it); val all = contacts.value; all?.let { index(it)[k] } ?: if (real) null else early[k] }
    private class Index(val of: List<Contact>, val map: Map<String, Contact>)
    @Volatile private var index = Index(emptyList(), emptyMap())
    private fun index(all: List<Contact>): Map<String, Contact> {
        index.let { if (it.of === all) return it.map }
        val m = HashMap<String, Contact>(all.size * 2); all.forEach { c -> c.numbers.forEach { m.putIfAbsent(it.key, c) } }
        index = Index(all, m); return m
    }

    /** Callers found one by one, for a call that starts Phony before all contacts are read. */
    private val early = ConcurrentHashMap<String, Contact>()
    fun meet(n: String): Boolean {
        if (real || !canContacts || byNumber(n) != null) return false
        val u = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n))
        val c = app.contentResolver.query(u, arrayOf(PhoneLookup.CONTACT_ID, PhoneLookup.LOOKUP_KEY, PhoneLookup.DISPLAY_NAME, PhoneLookup.PHOTO_THUMBNAIL_URI, PhoneLookup.PHOTO_URI), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(2)) Contact(it.getLong(0), it.str(1), it.str(2), false, it.getString(3), it.getString(4), listOf(Num(n, key(n), ""))) else null
        } ?: return false
        early[key(n)] = c; return true
    }

    /** Reads contacts and recents again. */
    fun refresh(wait: Long = 0) { newPeople = true; plan(wait) }
    /** Phony came to the front. Its watchers know whether anything changed, so usually there is nothing to read. */
    fun wake() { if (contacts.value == null || newPeople || newCalls || canContacts != watchPeople || canCalls != watchCalls || SystemClock.elapsedRealtime() - read > 6 * 3_600_000) refresh() else heard() }
    /** Messages may have changed. */
    fun heard() { historyTick.value++; scope.launch(Dispatchers.IO) { lock.withLock { runCatching { loadRecents() }.onFailure { Log.e("Phony", "recents", it) } } } }
    /** Whether Phony is on the screen. When it is not, changes can wait and be read together. */
    @Volatile var seen = false
    @Volatile private var newPeople = true
    @Volatile private var newCalls = true
    /** Whether [contacts] came from Android, and not from last time. */
    @Volatile private var real = false
    private var read = 0L
    private var due = 0L

    /** Bursts of changes become one reading. */
    @Synchronized private fun plan(wait: Long) {
        val at = SystemClock.elapsedRealtime() + wait
        if (due in 1..at) return
        due = at; job?.cancel()
        job = scope.launch(Dispatchers.IO) { delay(wait); lock.withLock { reload() } }
    }

    private fun reload() {
        synchronized(this) { due = 0; read = SystemClock.elapsedRealtime() }
        watch()
        val people = newPeople; newPeople = false; newCalls = false
        if (findCountry()) runCatching { db.rekey() }.onFailure { Log.e("Phony", "rekey", it) }
        val none = contacts.value == null
        if (!canContacts) Snapshot.forget()
        else if (none) Snapshot.read()?.let { l -> l.forEach { c -> c.numbers.forEach { keys[it.number] = it.key } }; contacts.compareAndSet(null, l); runCatching { loadRecents() } }
        if (canContacts && (people || none || !real)) runCatching { loadContacts() }
            .onSuccess { real = true; if (it != contacts.value) { forgetPhotos(); contacts.value = it; Snapshot.write(it) }; Shortcuts.refresh(it) }
            .onFailure { newPeople = true; Log.e("Phony", "contacts", it) }
        if (canCalls) runCatching { db.copyCallLog(app) }.onFailure { newCalls = true; Log.e("Phony", "call log", it) }
        runCatching { loadRecents() }.onFailure { Log.e("Phony", "recents", it) }
        historyTick.value++
    }

    private val peopleWatch by lazy { object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) { newPeople = true; plan(if (seen) 700 else 15_000) } } }
    private val callsWatch by lazy { object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) { newCalls = true; plan(400) } } }
    private fun watch() {
        val r = app.contentResolver
        if (canContacts && !watchPeople) { r.registerContentObserver(ContactsContract.AUTHORITY_URI, true, peopleWatch); watchPeople = true }
        if (canCalls && !watchCalls) { r.registerContentObserver(CallLog.Calls.CONTENT_URI, true, callsWatch); watchCalls = true }
        else if (!canCalls && watchCalls) { r.unregisterContentObserver(callsWatch); watchCalls = false }
    }

    fun loadContacts(): List<Contact> {
        val r = app.contentResolver
        val nums = HashMap<Long, MutableList<Num>>()
        val chats = HashMap<Long, MutableList<Chat>>()
        val videos = HashMap<Long, MutableList<Chat>>(); val voices = HashMap<Long, MutableList<Chat>>(); val places = HashMap<Long, MutableList<Num>>(); val emails = HashMap<Long, MutableList<Num>>()
        r.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.CONTACT_ID, Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.DATA3, Data.IS_SUPER_PRIMARY),
            "${Data.MIMETYPE} IN (?,?,?,?,?,?,?,?,?)", arrayOf(Phone.CONTENT_ITEM_TYPE, WA_MIME, WAB_MIME, WA_VIDEO, WAB_VIDEO, WA_VOICE, WAB_VOICE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE), "${Data.IS_SUPER_PRIMARY} DESC, ${Data._ID}")?.use { q ->
            while (q.moveToNext()) {
                val id = q.getLong(1); val mime = q.getString(2); val d1 = q.getString(3) ?: continue
                if (mime == Phone.CONTENT_ITEM_TYPE) {
                    val l = nums.getOrPut(id) { ArrayList() }; val k = key(d1)
                    if (l.none { it.key == k }) l += Num(d1, k, Phone.getTypeLabel(app.resources, q.getInt(4), q.getString(5)).toString(), q.getInt(6) != 0)
                } else if (mime == Email.CONTENT_ITEM_TYPE) {
                    val l = emails.getOrPut(id) { ArrayList() }; val k = d1.trim().lowercase()
                    if (k.isNotEmpty() && l.none { it.key == k }) l += Num(d1.trim(), k, Email.getTypeLabel(app.resources, q.getInt(4), q.getString(5)).toString(), q.getInt(6) != 0)
                } else if (mime == StructuredPostal.CONTENT_ITEM_TYPE) {
                    val t = d1.trim().replace(Regex("\\s*\n\\s*"), ", ")
                    if (t.isNotEmpty()) places.getOrPut(id) { ArrayList() } += Num(t, t.lowercase(), StructuredPostal.getTypeLabel(app.resources, q.getInt(4), q.getString(5)).toString(), q.getInt(6) != 0)
                } else {
                    val digits = d1.substringBefore('@').filter { it.isDigit() }
                    (when (mime) { WA_VIDEO, WAB_VIDEO -> videos; WA_VOICE, WAB_VOICE -> voices; else -> chats }).getOrPut(id) { ArrayList() } += Chat(Uri.withAppendedPath(Data.CONTENT_URI, q.getString(0)).toString(), mime, if (mime == WA_MIME || mime == WA_VIDEO || mime == WA_VOICE) WA else WAB, key("+$digits"))
                }
            }
        }
        val out = ArrayList<Contact>()
        r.query(Contacts.CONTENT_URI, arrayOf(Contacts._ID, Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.STARRED, Contacts.PHOTO_THUMBNAIL_URI, Contacts.PHOTO_URI),
            null, null, Contacts.SORT_KEY_PRIMARY)?.use { q ->
            while (q.moveToNext()) {
                val id = q.getLong(0)
                val name = q.getString(2)?.takeIf { it.isNotBlank() } ?: nums[id]?.firstOrNull()?.number ?: emails[id]?.firstOrNull()?.number ?: continue
                out += Contact(id, q.getString(1) ?: "", name, q.getInt(3) != 0, q.getString(4), q.getString(5), nums[id].orEmpty(), chats[id].orEmpty(), videos[id].orEmpty(), emails[id].orEmpty(), voices[id].orEmpty(), places[id].orEmpty())
            }
        }
        return out
    }

    private fun loadRecents() { (group(db.calls(null, 3000)) + (if (BuildConfig.PLAY) emptyList() else History.talks())).sortedByDescending { it.date }.let { if (it != recents.value) recents.value = it } }

    /** Puts back-to-back calls of the same kind with the same person into one row. */
    fun group(calls: List<CallRow>): List<Recent> {
        val out = ArrayList<Recent>(); var lastKey: String? = null
        for (c in calls) {
            val k = "${c.key}|${kind(c.type)}|${dayOf(c.date)}"
            if (k == lastKey) out[out.lastIndex] = out.last().let { it.copy(count = it.count + 1) }
            else out += Recent(Person(byNumber(c.number), c.number.takeIf { it.isNotBlank() }), c.type, c.date, 1, c.pkg)
            lastKey = k
        }
        return out
    }
    private fun kind(t: Int) = when (t) { CallLog.Calls.OUTGOING_TYPE -> 2; CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> 1; else -> 10 + t }

    val prefs get() = app.getSharedPreferences("phony", Context.MODE_PRIVATE)

    const val WA = "com.whatsapp"
    const val WAB = "com.whatsapp.w4b"
    const val WA_MIME = "vnd.android.cursor.item/vnd.com.whatsapp.profile"
    const val WA_VIDEO = "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
    const val WA_VOICE = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
    const val WAB_VOICE = "vnd.android.cursor.item/vnd.com.whatsapp.w4b.voip.call"
    const val WAB_VIDEO = "vnd.android.cursor.item/vnd.com.whatsapp.w4b.video.call"
    const val WAB_MIME = "vnd.android.cursor.item/vnd.com.whatsapp.w4b.profile"
}

fun Cursor.str(i: Int): String = getString(i) ?: ""
fun dayOf(ms: Long): Long = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()
