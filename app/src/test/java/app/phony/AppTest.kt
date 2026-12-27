package app.phony

import android.Manifest.permission.*
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import app.phony.call.ReachActivity
import app.phony.data.Repo
import app.phony.ui.Backdrop
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Opens the real app the ways a person or another app does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 35], qualifiers = "w390dp-h844dp-420dpi")
class AppTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private fun open(i: Intent) = ActivityScenario.launch<MainActivity>(i.setClass(app, MainActivity::class.java))

    /** Repo outlives each test, so contacts read by one must not reach the next. */
    @org.junit.Before fun forget() { Repo.contacts.value = null; Repo.recents.value = emptyList() }
    @Test fun firstLaunch() {
        open(Intent(Intent.ACTION_MAIN)).use {
            rule.onNodeWithText("Get started").performClick()
            rule.onNodeWithText("Set up Phony").assertExists()
            rule.onNodeWithText("Go to contacts").performClick()
            rule.onNodeWithText("Phony can't see your contacts yet.").assertExists()
            rule.onNodeWithContentDescription("Keypad").performClick()
            listOf("5", "0", "0").forEach { k -> rule.onNodeWithText(k).performClick() }
            rule.onNodeWithContentDescription("Number 500").assertExists()
        }
    }
    @Test fun startsOnFavoritesAndTapsOpenApps() {
        shadowOf(app).grantPermissions(READ_CONTACTS, READ_CALL_LOG)
        val launcher = android.content.IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val wa = android.content.ComponentName("com.whatsapp", "com.whatsapp.Main")
        shadowOf(app.packageManager).run { addActivityIfNotPresent(wa); addIntentFilterForActivity(wa, launcher) }
        open(Intent(Intent.ACTION_MAIN)).use {
            rule.onNodeWithText("Star the people you reach most.").assertExists()
            rule.onNodeWithContentDescription("Open WhatsApp").performClick(); rule.waitForIdle()
            org.junit.Assert.assertEquals("com.whatsapp", shadowOf(app).nextStartedActivity?.component?.packageName)
            rule.onNodeWithContentDescription("Open Phone").performClick()
            rule.onNodeWithText("Your calls and messages show up here.").assertExists()
        }
    }
    @Test fun menuHasBackgroundAndFavorites() {
        shadowOf(app).grantPermissions(READ_CONTACTS, READ_CALL_LOG)
        open(Intent(Intent.ACTION_MAIN)).use {
            rule.onNodeWithContentDescription("Menu").performClick(); rule.onNodeWithText("Background image").assertExists(); rule.onNodeWithText("Remove background image").assertDoesNotExist()
            Backdrop.set(app, android.graphics.Bitmap.createBitmap(3000, 1000, android.graphics.Bitmap.Config.ARGB_8888)); rule.waitForIdle()
            rule.onNodeWithText("Remove background image").performClick(); rule.waitForIdle()
            org.junit.Assert.assertNull(Backdrop.pic); org.junit.Assert.assertFalse(java.io.File(app.filesDir, "background.jpg").exists())
            rule.onNodeWithContentDescription("Menu").performClick(); rule.onNodeWithText("Edit favorites").performClick(); rule.onNodeWithText("Done").assertExists()
        }
    }
    @Test fun menuOpensNewScreens() {
        shadowOf(app).grantPermissions(READ_CONTACTS, READ_CALL_LOG)
        open(Intent(Intent.ACTION_MAIN)).use {
            listOf("Circles" to "Not shown", "Call stats" to "No calls in this time.", "Merge duplicates" to "No duplicates found.").forEach { (m, t) ->
                rule.onNodeWithContentDescription("Menu").performClick(); rule.onNodeWithText(m).performScrollTo().performClick()
                rule.waitUntil(10_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
                rule.onNodeWithContentDescription("Close").performClick()
            }
        }
    }
    /** Leaving Phony closes it. Unsaved work and visits to Settings are kept. */
    @Test fun leavingCloses() {
        shadowOf(app).grantPermissions(READ_CONTACTS, READ_CALL_LOG)
        open(Intent(Intent.ACTION_MAIN)).use {
            rule.onNodeWithContentDescription("Menu").performClick(); rule.onNodeWithText("Background image").performClick(); rule.waitForIdle()
            it.moveToState(androidx.lifecycle.Lifecycle.State.CREATED); it.onActivity { a -> org.junit.Assert.assertFalse("waits for the picture", a.isFinishing) }
            it.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            rule.onNodeWithContentDescription("New contact").performClick(); rule.waitUntil(5000) { rule.onAllNodesWithText("New contact").fetchSemanticsNodes().isNotEmpty() }
            rule.onNode(hasContentDescription("First name") and hasSetTextAction()).performTextInput("Ann"); rule.waitForIdle()
            it.moveToState(androidx.lifecycle.Lifecycle.State.CREATED); it.onActivity { a -> org.junit.Assert.assertFalse("keeps the draft", a.isFinishing) }
            it.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.onNodeWithText("Ann").assertExists()
        }
        var act: MainActivity? = null
        open(Intent(Intent.ACTION_MAIN)).use { it.onActivity { a -> act = a }; it.moveToState(androidx.lifecycle.Lifecycle.State.CREATED); org.junit.Assert.assertTrue(act!!.isFinishing) }
        open(Intent(Intent.ACTION_MAIN)).use { it.onActivity { a -> act = a }; rule.onNodeWithText("Favorites").assertExists(); androidx.test.espresso.Espresso.pressBackUnconditionally(); rule.waitForIdle(); org.junit.Assert.assertTrue(act!!.isFinishing) }
    }
    /** What a home screen icon does. */
    @Test fun shortcutCalls() {
        shadowOf(app).grantPermissions(READ_CONTACTS, READ_CALL_LOG, CALL_PHONE)
        ActivityScenario.launch<ReachActivity>(Intent(app, ReachActivity::class.java).putExtra("act", "Message").putExtra("number", "4155550142").putExtra("key", "+14155550142").putExtra("lookup", "gone")).use {
            shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(300); shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        org.junit.Assert.assertEquals("smsto:4155550142", shadowOf(app).nextStartedActivity?.dataString)
    }
    @Test fun dialLink() {
        shadowOf(app).grantPermissions(READ_CONTACTS, READ_CALL_LOG)
        open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:+14155550142"))).use { rule.onNodeWithContentDescription("Number +14155550142").assertExists() }
    }
    @Test fun addFromAnotherApp() {
        shadowOf(app).grantPermissions(READ_CONTACTS, WRITE_CONTACTS)
        open(Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.dir/contact").putExtra("phone", "5551234").putExtra("name", "Ann Lee")).use {
            rule.waitUntil(5000) { rule.onAllNodesWithText("New contact").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Lee").assertExists(); rule.onNodeWithText("5551234").assertExists()
        }
    }
}
