package app.phony

import android.Manifest.permission.*
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.phony.data.*
import app.phony.ui.Act
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Stands in for Android's contact store and, like the real one, refuses columns a table doesn't have. */
class StrictContacts : ContentProvider() {
    private val people = mapOf("_id" to 7L, "lookup" to "k7", "display_name" to "Maya Stern", "starred" to 1, "photo_thumb_uri" to null, "photo_uri" to null, "sort_key" to "Maya Stern")
    private val raws = listOf(
        mapOf("_id" to 70L, "contact_id" to 7L, "account_name" to "you@gmail.com", "account_type" to Acct.GOOGLE, "deleted" to 0),
        mapOf("_id" to 71L, "contact_id" to 7L, "account_name" to "WhatsApp", "account_type" to "com.whatsapp", "deleted" to 0))
    private fun data(id: Long, raw: Long, mime: String, d1: String?, d2: Any?, d3: String?) = mapOf("_id" to id, "contact_id" to 7L, "raw_contact_id" to raw, "mimetype" to "vnd.android.cursor.item/$mime", "data1" to d1, "data2" to d2, "data3" to d3, "is_super_primary" to 0)
    private val data = listOf(data(1, 70, "name", "Maya Stern", "Maya", "Stern"), data(2, 70, "phone_v2", "+14155550142", 2, null), data(3, 70, "email_v2", "maya@example.com", 1, null), data(4, 71, "phone_v2", "+14155550142", 2, null), data(5, 71, "vnd.com.whatsapp.profile", "14155550142@s.whatsapp.net", "WhatsApp", null), data(6, 71, "vnd.com.whatsapp.video.call", "14155550142@s.whatsapp.net", "WhatsApp", null))
    override fun query(u: Uri, cols: Array<String>?, sel: String?, args: Array<String>?, sort: String?): Cursor {
        if (broken && u.path == "/raw_contacts" && sel?.startsWith("contact_id") == true) throw IllegalArgumentException("broken")
        val rows = when (u.pathSegments[0]) { "contacts" -> listOf(people); "raw_contacts" -> raws; "data" -> data; else -> emptyList() }
        cols!!.forEach { c -> require(rows.isEmpty() || c in rows[0]) { "Invalid column $c" } }
        return MatrixCursor(cols).apply { rows.forEach { r -> addRow(cols.map { r[it] }) } }
    }
    override fun onCreate() = true
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    companion object { var broken = false }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 35], qualifiers = "w390dp-h844dp-420dpi")
class EditTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun people() {
        StrictContacts.broken = false
        Robolectric.setupContentProvider(StrictContacts::class.java, ContactsContract.AUTHORITY)
        shadowOf(app).grantPermissions(READ_CONTACTS, WRITE_CONTACTS)
        Repo.contacts.value = Repo.loadContacts(); Repo.recents.value = emptyList()
    }
    private fun openEditor(then: () -> Unit) = ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_MAIN)).use {
        rule.onNodeWithText("Maya Stern").performClick(); rule.onNodeWithContentDescription("Edit contact").performClick()
        val seen = { rule.onAllNodesWithText("Save").fetchSemanticsNodes().isNotEmpty() || ShadowToast.shownToastCount() > 0 }
        rule.waitUntil(10_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); seen() }
        then()
    }

    @Test fun opensWithNameNumberAndEmail() = openEditor {
        listOf("First name" to "Maya", "Last name" to "Stern", "Number" to "+14155550142", "Email" to "maya@example.com").forEach { (k, v) -> rule.onNode(hasContentDescription(k) and hasSetTextAction()).assert(hasText(v)) }
        rule.onNodeWithText("you@gmail.com").assertExists()
    }
    @Test fun asksBeforeLosingChanges() = openEditor {
        rule.onNode(hasContentDescription("First name") and hasSetTextAction()).performTextReplacement("Mia"); rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithText("Leave without saving?").assertExists(); rule.onNodeWithText("Keep editing").performClick(); rule.onNodeWithText("Mia").assertExists()
        androidx.test.espresso.Espresso.pressBack(); rule.onNodeWithText("Discard changes").performClick(); rule.onNodeWithText("Save").assertDoesNotExist(); rule.onNodeWithContentDescription("Edit contact").assertExists()
    }
    @Test fun leavesAtOnceWithoutChanges() = openEditor { rule.onNodeWithContentDescription("Close").performClick(); rule.onNodeWithContentDescription("Edit contact").assertExists() }
    /** Saving can give a contact another id. The page finds the person again. */
    @Test fun pageFollowsAPersonWhoseIdChanged() {
        openEditor { rule.onNodeWithContentDescription("Close").performClick(); Repo.contacts.value = Repo.contacts.value!!.map { it.copy(id = 99, lookup = "other") }; rule.waitForIdle(); rule.onNodeWithText("maya@example.com").assertExists() }
    }
    @Test fun readsTheEditableCopy() {
        val d = Store.load(7)!!
        assertEquals(70L, d.rawId); assertEquals(1L, d.nameId); assertEquals(Acct("you@gmail.com", Acct.GOOGLE), d.account); assertEquals(1, d.phones.size)
    }
    private fun ran(a: Act): Intent {
        shadowOf(app).grantPermissions(CALL_PHONE)
        shadowOf(app.packageManager).apply { listOf("com.whatsapp", "mail").forEach { addActivityIfNotPresent(android.content.ComponentName(it, "$it.Main")) }
            addIntentFilterForActivity(android.content.ComponentName("com.whatsapp", "com.whatsapp.Main"), android.content.IntentFilter(Intent.ACTION_VIEW).apply { addDataType("vnd.android.cursor.item/*"); addDataScheme("content"); addCategory(Intent.CATEGORY_DEFAULT) })
            addIntentFilterForActivity(android.content.ComponentName("mail", "mail.Main"), android.content.IntentFilter(Intent.ACTION_SENDTO).apply { addDataScheme("mailto"); addCategory(Intent.CATEGORY_DEFAULT) }) }
        val p = Person(Repo.contacts.value!!.single(), null); Actions.run(app, p, a, Actions.settled(p, a)!!)
        return shadowOf(app).nextStartedActivity
    }
    @Test fun videoOpensWhatsAppsOwnRow() = ran(Act.Video).let { assertEquals("content://com.android.contacts/data/6", it.dataString); assertEquals(Repo.WA_VIDEO, it.type); assertEquals("com.whatsapp", it.`package`) }
    @Test fun whatsAppStillOpensTheChat() = ran(Act.WhatsApp).let { assertEquals("content://com.android.contacts/data/5", it.dataString) }
    @Test fun emailWritesToThem() = ran(Act.Email).let { assertEquals(Intent.ACTION_SENDTO, it.action); assertEquals("mailto:maya@example.com", Uri.decode(it.dataString)) }
    @Test fun aFailedReadDoesNotCrash() { StrictContacts.broken = true; openEditor { assertEquals("Could not open this contact", ShadowToast.getTextOfLatestToast()); rule.onNodeWithText("Save").assertDoesNotExist() } }
}
