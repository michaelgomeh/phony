package app.phony.data

import android.accounts.Account
import android.content.ContentProviderOperation
import android.content.ContentProviderOperation.newDelete
import android.content.ContentProviderOperation.newInsert
import android.content.ContentProviderOperation.newUpdate
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.BlockedNumberContract.BlockedNumbers
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.ContactsContract.AggregationExceptions
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts

/** Where a contact is saved. A null name means this phone only. */
data class Acct(val name: String?, val type: String?) {
    val google get() = type == GOOGLE
    companion object { const val GOOGLE = "com.google"; val PHONE = Acct(null, null) }
}

/** One number or email in the editor. [id] is null until it is saved. */
data class Field(val id: Long?, val value: String, val type: Int, val custom: String? = null, val raw: Long? = null, /** The same number in another copy of this person. */ val twins: List<Long> = emptyList())

data class Draft(
    val contactId: Long? = null, val rawId: Long? = null, val account: Acct = Acct.PHONE, val joinTo: Long? = null,
    val first: String = "", val last: String = "", val nameId: Long? = null, val phones: List<Field> = emptyList(), val emails: List<Field> = emptyList(),
    val photo: String? = null,
    /** Other copies that Android shows as this same person. */
    val others: List<Long> = emptyList(),
)

/** Writes to Android's contact store. The phone's own Google sync carries the changes to the account. */
object Store {
    private val r get() = Repo.app.contentResolver
    /** Copies that belong to chat apps or the SIM can't be edited, so changes never go there. */
    private fun writable(type: String?, readOnly: Set<String>) = type !in readOnly && (type == null || type == Acct.GOOGLE || listOf("whatsapp", "telegram", "signal", "viber", "sim", "messenger").none { it in type })

    fun load(id: Long): Draft? {
        data class Raw(val id: Long, val a: Acct, val ok: Boolean)
        // Accounts whose sync only brings contacts in would undo our changes.
        val fixed = runCatching { ContentResolver.getSyncAdapterTypes().filter { it.authority == ContactsContract.AUTHORITY && !it.supportsUploading() }.map { it.accountType }.toSet() }.getOrDefault(emptySet())
        val raws = r.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE),
            "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0", arrayOf("$id"), null)?.use { q ->
            buildList { while (q.moveToNext()) add(Raw(q.getLong(0), Acct(q.getString(1), q.getString(2)), writable(q.getString(2), fixed))) }
        }.orEmpty()
        if (raws.isEmpty()) return null
        val main = raws.filter { it.ok }.sortedByDescending { it.a.google }.firstOrNull()
        val ok = raws.filter { it.ok }.map { it.id }.toSet()
        var d = Draft(id, main?.id, main?.a ?: defaultAccount(), if (main == null) raws.first().id else null, others = if (main == null) emptyList() else raws.map { it.id } - main.id)
        val phones = ArrayList<Field>(); val emails = ArrayList<Field>()
        r.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.RAW_CONTACT_ID, Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.DATA3), "${Data.CONTACT_ID}=?", arrayOf("$id"), Data._ID)?.use { q ->
            while (q.moveToNext()) {
                val raw = q.getLong(1); val mine = raw in ok
                when (q.getString(2)) {
                    StructuredName.CONTENT_ITEM_TYPE -> if (raw == main?.id || (main == null && d.first.isEmpty() && d.last.isEmpty())) {
                        val given = q.str(4); val family = q.str(5)
                        d = d.copy(first = if (given.isEmpty() && family.isEmpty()) q.str(3) else given, last = family, nameId = if (raw == main?.id) q.getLong(0) else null)
                    }
                    Phone.CONTENT_ITEM_TYPE -> q.str(3).let { v ->
                        // With no editable copy yet, the read-only numbers are copied into the new one.
                        val at = phones.indexOfFirst { Repo.key(it.value) == Repo.key(v) }
                        if (at >= 0) { if (mine && phones[at].id != null) phones[at] = phones[at].let { it.copy(twins = it.twins + q.getLong(0)) } }
                        else if (v.isNotEmpty() && (mine || main == null)) phones += Field(if (mine) q.getLong(0) else null, v, q.getInt(4), q.getString(5), if (mine) raw else null)
                    }
                    Email.CONTENT_ITEM_TYPE -> if (mine && q.str(3).isNotEmpty()) {
                        val at = emails.indexOfFirst { it.value.equals(q.str(3), true) }
                        if (at >= 0) emails[at] = emails[at].let { it.copy(twins = it.twins + q.getLong(0)) } else emails += Field(q.getLong(0), q.str(3), q.getInt(4), q.getString(5), raw)
                    }
                }
            }
        }
        val photo = r.query(ContentUris.withAppendedId(Contacts.CONTENT_URI, id), arrayOf(Contacts.PHOTO_URI), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        return d.copy(phones = phones, emails = emails, photo = photo)
    }

    /** Builds the changes between [old] and [new]. [photo] is a new JPEG; [dropPhoto] removes the current one. */
    fun changes(old: Draft?, new: Draft, photo: ByteArray?, dropPhoto: Boolean): ArrayList<ContentProviderOperation> {
        val ops = ArrayList<ContentProviderOperation>()
        val raw = new.rawId
        if (raw == null) ops += newInsert(RawContacts.CONTENT_URI).withValue(RawContacts.ACCOUNT_TYPE, new.account.type).withValue(RawContacts.ACCOUNT_NAME, new.account.name).build()
        fun insert(mime: String) = newInsert(Data.CONTENT_URI).apply { if (raw == null) withValueBackReference(Data.RAW_CONTACT_ID, 0) else withValue(Data.RAW_CONTACT_ID, raw) }.withValue(Data.MIMETYPE, mime)
        val named = new.first.isNotBlank() || new.last.isNotBlank()
        if (new.nameId != null) {
            // The full name is left out so that Android rebuilds it from its parts. As the main name it also shows when copies are joined.
            if (old?.first != new.first || old.last != new.last) ops += newUpdate(ContentUris.withAppendedId(Data.CONTENT_URI, new.nameId))
                .withValue(StructuredName.GIVEN_NAME, new.first.trim()).withValue(StructuredName.FAMILY_NAME, new.last.trim()).withValue(Data.IS_SUPER_PRIMARY, 1).build()
        } else if (named) ops += insert(StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.GIVEN_NAME, new.first.trim()).withValue(StructuredName.FAMILY_NAME, new.last.trim()).build()

        fun fields(was: List<Field>, now: List<Field>, mime: String) {
            val keep = now.filter { it.value.isNotBlank() }
            was.filter { o -> o.id != null && keep.none { it.id == o.id } }.forEach { o -> (o.twins + o.id!!).forEach { ops += newDelete(ContentUris.withAppendedId(Data.CONTENT_URI, it)).build() } }
            keep.forEach { f ->
                val o = was.firstOrNull { it.id != null && it.id == f.id }
                if (o != null && o.value == f.value && o.type == f.type && o.custom == f.custom) return@forEach
                val b = if (f.id != null) newUpdate(ContentUris.withAppendedId(Data.CONTENT_URI, f.id)) else insert(mime)
                if (o != null && o.value != f.value) o.twins.forEach { ops += newUpdate(ContentUris.withAppendedId(Data.CONTENT_URI, it)).withValue(Data.DATA1, f.value.trim()).build() }
                ops += b.withValue(Data.DATA1, f.value.trim()).withValue(Data.DATA2, f.type).withValue(Data.DATA3, if (f.type == 0) f.custom ?: "Other" else null).build()
            }
        }
        fields(old?.phones.orEmpty(), new.phones, Phone.CONTENT_ITEM_TYPE)
        fields(old?.emails.orEmpty(), new.emails, Email.CONTENT_ITEM_TYPE)

        if ((photo != null || dropPhoto) && new.contactId != null) ops += newDelete(Data.CONTENT_URI)
            .withSelection("${Data.CONTACT_ID}=? AND ${Data.MIMETYPE}=?" + if (dropPhoto) "" else " AND ${Data.RAW_CONTACT_ID}=${raw ?: -1}", arrayOf("${new.contactId}", Photo.CONTENT_ITEM_TYPE)).build()
        if (photo != null) ops += insert(Photo.CONTENT_ITEM_TYPE).withValue(Photo.PHOTO, photo).withValue(Data.IS_SUPER_PRIMARY, 1).build()

        // Without this, Android can take the copies apart once their names or numbers differ.
        if (raw != null && old != null && (old.first != new.first || old.last != new.last || old.phones != new.phones || old.emails != new.emails)) new.others.forEach {
            ops += newUpdate(AggregationExceptions.CONTENT_URI).withValue(AggregationExceptions.TYPE, AggregationExceptions.TYPE_KEEP_TOGETHER).withValue(AggregationExceptions.RAW_CONTACT_ID1, raw).withValue(AggregationExceptions.RAW_CONTACT_ID2, it).build()
        }
        if (raw == null && new.joinTo != null) ops += newUpdate(AggregationExceptions.CONTENT_URI).withValue(AggregationExceptions.TYPE, AggregationExceptions.TYPE_KEEP_TOGETHER)
            .withValue(AggregationExceptions.RAW_CONTACT_ID1, new.joinTo).withValueBackReference(AggregationExceptions.RAW_CONTACT_ID2, 0).build()
        return ops
    }

    /** Saves and returns the contact's id. */
    fun save(old: Draft?, new: Draft, photo: ByteArray?, dropPhoto: Boolean): Long? {
        val ops = changes(old, new, photo, dropPhoto)
        val res = if (ops.isEmpty()) emptyArray() else r.applyBatch(ContactsContract.AUTHORITY, ops)
        if (new.rawId == null) Repo.prefs.edit().putString("acct", new.account.name).putString("acctType", new.account.type).putBoolean("acctSet", true).apply()
        sync(new.account)
        val raw = new.rawId ?: res.firstOrNull()?.uri?.let { ContentUris.parseId(it) } ?: return new.contactId
        return r.query(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw), arrayOf(RawContacts.CONTACT_ID), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: new.contactId
    }

    private fun sync(a: Acct) {
        if (a.name == null || a.type == null) return
        runCatching {
            ContentResolver.requestSync(Account(a.name, a.type), ContactsContract.AUTHORITY, Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true); putBoolean(ContentResolver.SYNC_EXTRAS_UPLOAD, true)
            })
        }
    }

    /** True when the phone is set not to sync this account's contacts, so changes would stay on the phone. */
    fun syncOff(a: Acct): Boolean = a.google && runCatching {
        !ContentResolver.getMasterSyncAutomatically() || !ContentResolver.getSyncAutomatically(Account(a.name!!, a.type!!), ContactsContract.AUTHORITY)
    }.getOrDefault(false)

    /** Google accounts that already hold contacts or groups. Android doesn't let apps list accounts directly. */
    fun googleAccounts(): List<Acct> {
        val out = LinkedHashSet<Acct>()
        for (u in listOf(ContactsContract.Groups.CONTENT_URI, RawContacts.CONTENT_URI)) runCatching {
            r.query(u, arrayOf(RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE), "${RawContacts.ACCOUNT_TYPE}=?", arrayOf(Acct.GOOGLE), null)?.use { q -> while (q.moveToNext()) q.getString(0)?.let { out += Acct(it, Acct.GOOGLE) } }
        }
        val saved = saved()
        if (saved?.google == true) out += saved
        return out.toList()
    }
    private fun saved() = Repo.prefs.let { if (it.getBoolean("acctSet", false)) Acct(it.getString("acct", null), it.getString("acctType", null)) else null }
    fun defaultAccount(): Acct = saved() ?: googleAccounts().firstOrNull() ?: Acct.PHONE

    private fun raws(contacts: List<Long>): Map<Long, List<Long>> {
        val out = HashMap<Long, MutableList<Long>>()
        r.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.CONTACT_ID), "${RawContacts.CONTACT_ID} IN (${contacts.joinToString(",")}) AND ${RawContacts.DELETED}=0", null, null)?.use { q -> while (q.moveToNext()) out.getOrPut(q.getLong(1)) { ArrayList() } += q.getLong(0) }
        return out
    }
    private fun tie(pairs: List<Pair<Long, Long>>, type: Int) = pairs.chunked(200).forEach { part ->
        r.applyBatch(ContactsContract.AUTHORITY, ArrayList(part.map { (a, b) -> newUpdate(AggregationExceptions.CONTENT_URI).withValue(AggregationExceptions.TYPE, type).withValue(AggregationExceptions.RAW_CONTACT_ID1, a).withValue(AggregationExceptions.RAW_CONTACT_ID2, b).build() }))
    }
    private fun merged() = Repo.prefs.getStringSet("merged", null).orEmpty()

    /** Makes Android show these contacts as one. Every copy stays as it is, so [split] can undo it. */
    fun merge(people: List<Contact>) {
        val groups = raws(people.map { it.id }).values.toList(); val pairs = ArrayList<Pair<Long, Long>>()
        for (i in groups.indices) for (j in i + 1 until groups.size) for (a in groups[i]) for (b in groups[j]) pairs += minOf(a, b) to maxOf(a, b)
        tie(pairs, AggregationExceptions.TYPE_KEEP_TOGETHER)
        Repo.prefs.edit().putStringSet("merged", merged() + pairs.map { "${it.first}-${it.second}" }).apply()
    }
    private fun mergedIn(c: Contact): List<String> { val ids = raws(listOf(c.id)).values.flatten().toSet(); return merged().filter { p -> p.split('-').all { it.toLong() in ids } } }
    fun canSplit(c: Contact) = merged().isNotEmpty() && mergedIn(c).isNotEmpty()
    /** Takes apart what [merge] put together. */
    fun split(c: Contact) {
        val l = mergedIn(c)
        tie(l.map { p -> p.split('-').let { it[0].toLong() to it[1].toLong() } }, AggregationExceptions.TYPE_KEEP_SEPARATE)
        Repo.prefs.edit().putStringSet("merged", merged() - l.toSet()).apply()
    }

    fun star(c: Contact, on: Boolean) {
        r.update(ContentUris.withAppendedId(Contacts.CONTENT_URI, c.id), ContentValues().apply { put(Contacts.STARRED, if (on) 1 else 0) }, null, null)
    }

    fun delete(c: Contact) { r.delete(Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, c.lookup), null, null) }

    fun isBlocked(n: String) = runCatching { android.provider.BlockedNumberContract.isBlocked(Repo.app, n) }.getOrDefault(false)
    fun block(numbers: List<String>, on: Boolean) = numbers.forEach { n ->
        if (on) r.insert(BlockedNumbers.CONTENT_URI, ContentValues().apply { put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, n) })
        else android.provider.BlockedNumberContract.unblock(Repo.app, n)
    }

    /** Deletes calls with these numbers from Android's call log and from Phony. */
    fun clearCalls(keys: Set<String>) {
        val ids = if (!Repo.canCalls) emptyList() else r.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER), null, null, null)?.use { q ->
            buildList { while (q.moveToNext()) if (Repo.key(q.str(1)) in keys) add(q.getLong(0)) }
        }.orEmpty()
        ids.chunked(500).forEach { r.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} IN (${it.joinToString(",")})", null) }
        Repo.db.forgetCalls(keys)
        Repo.refresh()
    }
}
