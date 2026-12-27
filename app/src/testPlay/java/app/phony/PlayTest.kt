package app.phony

import android.Manifest.permission.*
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.phony.data.*
import app.phony.ui.Act
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What Google Play asks of the version it gets. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-420dpi")
class PlayTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private fun open(f: () -> Unit) = ActivityScenario.launch<MainActivity>(Intent(Intent.ACTION_MAIN).setClass(app, MainActivity::class.java)).use { rule.waitForIdle(); f() }
    private fun pic(n: String) { rule.waitForIdle(); rule.onAllNodes(isRoot()).onFirst().captureRoboImage("build/shots_play/$n.png") }

    @Test fun asksForNothingItMayNotHave() {
        val i = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES)
        assertEquals("app.phony.dialer", i.packageName)
        listOf(READ_SMS, INTERNET, RECEIVE_SMS, SEND_SMS).forEach { assertFalse(it, it in i.requestedPermissions!!) }
        assertTrue(i.services!!.none { "ChatListener" in it.name })
    }
    @Test fun callLogOnlyAsThePhoneApp() {
        shadowOf(app).grantPermissions(READ_CONTACTS, WRITE_CONTACTS, READ_CALL_LOG)
        assertFalse(Repo.canCalls)
        shadowOf(app.getSystemService(android.app.role.RoleManager::class.java)).addHeldRole(android.app.role.RoleManager.ROLE_DIALER)
        assertTrue(Repo.canCalls); assertFalse(Repo.canSms)
    }
    @Test fun setupAsksForTheRoleBeforeTheCallLog() {
        open {
            rule.onNodeWithText("Call, message or email anyone by pulling their face to an app.").assertExists(); pic("welcome")
            rule.onNodeWithText("Get started").performClick(); pic("setup")
            val y = listOf("Contacts", "Phone app", "Call history").map { rule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
            assertEquals(y.sorted(), y); rule.onNodeWithText("WhatsApp history").assertDoesNotExist(); rule.onNodeWithText("Messages").assertDoesNotExist()
        }
    }
    @Test fun privacyAndDeleting() {
        shadowOf(app).grantPermissions(READ_CONTACTS)
        Repo.db.addChats(listOf(ChatRow("wa", "Dad", "+1", "hi", false, 5, History.IMPORT)))
        open {
            pic("home")
            rule.onNodeWithContentDescription("Menu").performClick(); pic("menu"); rule.onNodeWithText("Privacy policy").performScrollTo().performClick()
            rule.onNodeWithText("Keeping and deleting your data").assertExists(); pic("privacy"); rule.onNodeWithContentDescription("Close").performClick()
            rule.onNodeWithContentDescription("Menu").performClick(); rule.onNodeWithText("Delete saved history").performScrollTo().performClick(); pic("delete")
            rule.onNodeWithText("Delete history").performClick(); Thread.sleep(800); rule.waitForIdle()
            assertTrue(Repo.db.chats(listOf("+1"), null).isEmpty())
        }
    }
    @Test fun namesAndOrder() {
        assertEquals(listOf(Act.Phone, Act.Speaker, Act.Message, Act.WhatsApp), Circles.START.take(4))
        assertTrue(Act.entries.none { "WA " in it.label || "WA " in it.button })
    }
}
