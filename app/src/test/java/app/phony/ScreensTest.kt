package app.phony

import android.app.Application
import android.provider.CallLog.Calls as Log
import android.telecom.Call
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.phony.call.*
import app.phony.data.*
import app.phony.ui.*
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-420dpi")
abstract class Screens(private val set: String = "", private val light: Boolean = false, private val scale: Float = 1f) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val names = listOf("Amara Okafor", "Ben Whitlock", "Carla Mendes", "Dad", "Daniel Roth", "Elif Kaya", "Grace Lin", "Hugo Laurent", "Jonas Berg", "Leila Haddad", "Maya Stern", "Mom")
    private val people = names.mapIndexed { i, n -> Contact(i.toLong(), "k$i", n, i % 3 == 0, numbers = listOf(Num("+1 415 555 01${10 + i}", "+1415555011$i", "Mobile")) + if (n.startsWith("Maya")) listOf(Num("+1 415 555 0178", "+14155550178", "Work")) else emptyList(), emails = if (n.startsWith("Maya")) listOf(Num("maya@example.com", "maya@example.com", "Home")) else emptyList()) }
    private val maya = Person(people[10], null)
    private val dad = Person(people[3], null)

    private fun shot(name: String, prep: () -> Unit = {}, ui: @Composable () -> Unit) {
        Repo.init(RuntimeEnvironment.getApplication()); Repo.country = "US"
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.READ_CALL_LOG)
        rule.mainClock.autoAdvance = true
        RuntimeEnvironment.setFontScale(scale)
        rule.setContent { val calls = listOf("call", "coming", "two", "land_pad", "sim", "conference", "strip").any { it in name } && name != "duringcall"
            androidx.compose.runtime.CompositionLocalProvider(LocalLook provides if (light && !calls) Look.LIGHT else Look.DARK) { Backed(ui) } }; prep(); rule.mainClock.autoAdvance = false; rule.mainClock.advanceTimeBy(400)
        rule.onAllNodes(isRoot()).onFirst().captureRoboImage("build/shots$set/$name.png")
    }
    private var opened: Person? = null; private var dropped: Pair<Person, Act>? = null
    private fun recents(): List<Recent> { val t = System.currentTimeMillis(); return listOf(Recent(Person(people[11], null), Log.OUTGOING_TYPE, t - 60000, 1, null), Recent(Person(null, "+14155550199"), Log.MISSED_TYPE, t - 120000, 1, null), Recent(dad, Log.MISSED_TYPE, t - 180000, 2, null), Recent(maya, 0, t - 200000, 1, null, Note(Act.WhatsApp, "when do you come")), Recent(Person(null, null, "Blue Door Cafe"), 0, t - 300000, 1, null, Note(Act.WhatsApp, "Your table for four is ready at eight tonight")), Recent(Person(null, "MyBank"), 0, t - 400000, 1, null, Note(Act.Message, "Your code is 123456")), Recent(maya, Log.INCOMING_TYPE, t - 86400000, 1, null)) }
    @Composable private fun home(s: HomeState, unfinished: Boolean = false) = Home(s, people, recents(), { opened = it }, { p, a -> dropped = p to a }, {}, {}, {}, {}, {}, unfinished)

    @Test fun all() { shot("all") { home(HomeState(Tab.All).also { st = it }) }; rule.onNodeWithText("Dad").performClick(); rule.mainClock.advanceTimeBy(500); assertEquals("Dad", opened?.name) }
    @Test fun favorites() = shot("favorites") { home(HomeState(Tab.Favorites)) }
    @Test fun messagesInRecents() {
        var talk: Recent? = null
        shot("recentsmessages", prep = { rule.onAllNodesWithText("Messages").onFirst().performClick(); rule.waitForIdle() }) { Home(HomeState(Tab.Recents), people, recents(), { opened = it }, { _, _ -> }, {}, {}, {}, {}, {}, onTalk = { talk = it }) }
        rule.onNodeWithText("when do you come").performClick(); rule.mainClock.advanceTimeBy(500)
        assertEquals("when do you come", talk?.note?.text); assertNull(opened); rule.onNodeWithText("Dad").assertDoesNotExist()
    }
    @Test fun recentsTab() = shot("recents") { home(HomeState(Tab.Recents), true) }

    private var st: HomeState? = null
    @Test fun dragToWhatsApp() {
        val s = HomeState(Tab.All)
        shot("dragging", prep = {
            rule.onNodeWithText("Dad").performTouchInput { down(Offset(60f, 40f)); repeat(12) { moveBy(Offset(55f, 3f)) } }
            rule.waitForIdle()
        }) { home(s) }
        assertEquals("Dad", s.pull?.person?.name); assertNotNull(s.pull?.hot)
        val hot = s.pull!!.hot
        rule.onNodeWithText("Elif Kaya").assertExists()
        rule.onAllNodesWithText("Dad").onFirst().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(200)
        assertNull(s.pull); assertEquals(dad to hot, dropped); assertNull(opened)
    }
    @Test fun dropOutsideDoesNothing() {
        val s = HomeState(Tab.All)
        shot("dragging2", prep = { rule.onNodeWithText("Dad").performTouchInput { down(Offset(60f, 40f)); repeat(5) { moveBy(Offset(30f, 0f)) }; up() } }) { home(s) }
        assertNull(s.pull); assertNull(dropped)
    }
    @Test fun verticalMoveScrolls() {
        val s = HomeState(Tab.All)
        shot("scrolled", prep = { rule.onNodeWithText("Grace Lin").performTouchInput { swipeUp(startY = 60f, endY = -900f) } }) { home(s) }
        assertNull(dropped); assertNull(s.pull); assertTrue(s.lists[Tab.All]!!.canScrollBackward)
    }

    private fun picture(vararg colors: Int) = android.graphics.Bitmap.createBitmap(300, 600, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
        android.graphics.Canvas(b).drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 300f, 600f, colors, null, android.graphics.Shader.TileMode.CLAMP) }) }
    @Test fun lightBackground() { try { Backdrop.pic = Backdrop.make(picture(0xFFFFFFFF.toInt(), 0xFFFFE9B0.toInt(), 0xFFFFFFFF.toInt())); shot("bg_light") { home(HomeState(Tab.Recents)) } } finally { Backdrop.pic = null } }
    @Test fun darkBackground() { try { Backdrop.pic = Backdrop.make(picture(0xFF0B3D2E.toInt(), 0xFFE0703A.toInt(), 0xFF101820.toInt())); shot("bg_dark") { home(HomeState()) } } finally { Backdrop.pic = null } }
    @Test fun keypadBackground() { try { Backdrop.pic = Backdrop.make(picture(0xFF3A7BD5.toInt(), 0xFFFAFAFA.toInt())); shot("bg_keypad") { Keypad("629", {}, people, {}, { _, _ -> }, { _, _ -> }, {}, {}) } } finally { Backdrop.pic = null } }
    @Test fun tapAnApp() {
        val tapped = ArrayList<Act>()
        shot("tap") { Home(HomeState(), people, recents(), {}, { p, a -> dropped = p to a }, {}, {}, {}, {}, {}, onApp = { tapped += it }) }
        Circles.shown.forEach { rule.onNodeWithContentDescription("Open ${it.label}").performClick() }; rule.mainClock.advanceTimeBy(300)
        assertEquals(Circles.shown, tapped); assertNull(dropped)
    }
    @Test fun duringCall() = shot("duringcall") { Home(HomeState(Tab.All), people, recents(), {}, { _, _ -> }, {}, {}, {}, {}, {}, true, "Maya") }
    @Test fun number() = shot("number") { home(HomeState(Tab.All)); NumberSheet(maya, Act.WhatsApp, maya.numbers, {}) { _, _ -> } }
    @Test fun editFavorites() = shot("editfavorites") { EditFavorites(people, { _, _ -> }, {}) }
    @Test fun person() {
        val t = java.time.LocalDate.now().atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(); val d = 86_400_000L
        shot("person") { PersonPage(maya, listOf(Event(Act.WhatsApp, "See you at seven then", "WhatsApp from Maya", t), Event(Act.Phone, "Outgoing call", "4 min", t - 100000), Event(Act.Message, "Your parcel is at mine", "Message from Maya", t - 9000000),
            Event(Act.WhatsApp, "Chat opened from Phony", "WhatsApp", t - d), Event(Act.Phone, "Missed call", "No answer", t - d - 5, true)), true, {}, {}, {}, {}, {}, {}, {}) }
    }
    @Test fun unknown() = shot("unknown") { PersonPage(Person(null, "+14155550199"), emptyList(), false, {}, {}, {}, {}, {}, {}, {}, Act.WhatsApp) }
    @Test fun keypad() = shot("keypad") { Keypad("629", {}, people, {}, { _, _ -> }, { _, _ -> }, {}, {}) }
    @Test fun editor() = shot("editor") { val d = Draft(1, 2, Acct("you@gmail.com", Acct.GOOGLE), first = "Maya", last = "Stern", nameId = 3, phones = listOf(Field(1, "+1 555 0142", 2), Field(2, "+1 555 0178", 3)), emails = listOf(Field(4, "maya@example.com", 1))); Editor(EditState(d, d), emptyList(), true, {}, {}, {}, {}, {}, {}, {}) }
    @Test fun newContact() = shot("newcontact", prep = { rule.onNodeWithText("This phone only").performClick() }) { Editor(EditState(null, Draft()), listOf(Acct("you@gmail.com", Acct.GOOGLE)), false, {}, {}, {}, {}, {}, {}, {}) }
    @Test fun welcome() = shot("welcome") { Welcome {} }
    @Test fun setup() = shot("setup") { Setup(listOf(Step("Contacts and calls", "Shows your people and saves changes to Google.", true) {}, Step("Phone app", "Makes Phony answer and place your calls.", false) {}, Step("Messages", "Shows texts in each person’s history.", false) {}, Step("WhatsApp history", "Keeps the WhatsApp notifications that arrive from now on. Older chats can be added with Export chat in WhatsApp.", false) {}, Step("Call alerts", "Shows incoming calls, also on the lock screen.", false) {}), true, {}, {}) }

    private val did = ArrayList<String>()
    private val acts = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CallActs::class.java)) { me, m, a -> if (m.name == "equals") me === a[0] else if (m.name == "hashCode") 1 else { did += m.name + a.orEmpty().joinToString(",", "(", ")"); null } } as CallActs
    private fun line(p: Person, s: Int, id: Int = 1) = Line(id, p, s, System.currentTimeMillis() - 134_000, label = "mobile")
    @Test fun incoming() {
        shot("incoming") { CallScreen(listOf(line(Person(people[10], "+14155550142"), Call.STATE_RINGING)), Audio(), acts) }
        rule.onNodeWithContentDescription("Answer").performClick(); rule.mainClock.advanceTimeBy(300)
        assertEquals(listOf("answer(1)"), did)
    }
    @Test fun incomingDrag() {
        shot("incomingdrag", prep = { rule.onRoot().performTouchInput { down(Offset(centerX, height * .37f)); repeat(10) { moveBy(Offset(-24f, 40f)) } }; rule.waitForIdle() }) { CallScreen(listOf(line(maya, Call.STATE_RINGING)), Audio(), acts) }
        rule.onRoot().performTouchInput { up() }; rule.mainClock.advanceTimeBy(300)
        assertEquals("decline(1,null)", did.single())
    }
    /** A made-up portrait, saved as a file the app can read. */
    private fun portrait(): Person {
        val b = android.graphics.Bitmap.createBitmap(720, 720, android.graphics.Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val p = android.graphics.Paint(1)
        c.drawColor(0xFFE9C9A0.toInt()); p.color = 0xFF3F7F6B.toInt(); c.drawOval(120f, 470f, 600f, 1000f, p); p.color = 0xFFC98B62.toInt(); c.drawCircle(360f, 300f, 170f, p); p.color = 0xFF3A2418.toInt(); c.drawArc(180f, 100f, 540f, 440f, 180f, 180f, true, p)
        val f = java.io.File(RuntimeEnvironment.getApplication().filesDir, "p.jpg"); f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        return Person(people[10].copy(photo = "file://$f", bigPhoto = "file://$f"), "+14155550142")
    }
    private fun loaded() { repeat(20) { Thread.sleep(50); rule.waitForIdle() } }
    @Test fun incomingPhoto() {
        val p = portrait(); shot("incoming_photo", ::loaded) { CallScreen(listOf(line(p, Call.STATE_RINGING)), Audio(), acts) }
        rule.onNodeWithContentDescription("Answer").performClick(); assertEquals("answer(1)", did.last())
    }
    @Test fun oncallPhoto() { val p = portrait(); shot("oncall_photo", ::loaded) { CallScreen(listOf(line(p, Call.STATE_ACTIVE)), Audio(), acts) } }
    @Test fun popup() {
        var up by mutableStateOf(true); var gone = 0; var out = 0
        shot("popup") { androidx.compose.foundation.layout.Box { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFFE9C9A0))); Popup(up, { out++; up = false }, { gone++ }) { Backed { home(HomeState(Tab.All)) } } } }
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Search").assertExists(); rule.onRoot().performTouchInput { click(Offset(centerX, 300f)) }; rule.waitForIdle(); assertEquals(0, out)
        rule.onRoot().performTouchInput { click(Offset(centerX, 60f)) }; rule.waitForIdle(); assertEquals(1, out); assertEquals(1, gone)
    }
    @Test fun strip() {
        val ran = ArrayList<String>()
        shot("strip") { androidx.compose.foundation.layout.Column { AfterStrip(maya, 254, {}, {}, {}, {}); androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.weight(1f)); AfterStrip(Person(null, "+14155550199"), 0, { ran += "wa" }, { ran += "redial" }, { ran += "save" }, { ran += "close" }) } }
        rule.onAllNodesWithText("Save").assertCountEquals(1)
        listOf("WhatsApp", "Redial").forEach { rule.onAllNodesWithText(it).onLast().performClick() }; rule.onNodeWithText("Save").performClick(); assertEquals(listOf("wa", "redial", "save"), ran)
    }
    @Test fun circles() {
        var l by mutableStateOf(Circles.START)
        shot("circles") { CirclesScreen(l, { l = it }, {}) }
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Move Phone").performTouchInput { down(center); repeat(30) { moveBy(Offset(0f, 14f)) }; up() }; rule.waitForIdle()
        assertTrue("$l", l.indexOf(Act.Phone) in 1..3); assertEquals(Circles.START.toSet(), l.toSet())
        rule.onNodeWithContentDescription("Hide Email").performClick(); assertFalse(Act.Email in l)
        rule.onNodeWithContentDescription("Show Telegram").performScrollTo().performClick(); assertEquals(Act.Telegram, l.last())
    }
    @Test fun dupes() {
        val a = maya.contact!!; val merged = ArrayList<Dupe>()
        val found = Dupes.find(listOf(a, a.copy(id = 90, lookup = "x", photo = null), people[3], people[3].copy(id = 91, lookup = "y"), people[0], Contact(92, "z", "Amara O.", numbers = people[0].numbers)))
        shot("dupes") { DupesScreen(found, { merged += it }, {}, {}) }
        rule.onNodeWithText("Merge 2 exact matches").performClick(); assertEquals(2, merged.size)
    }
    @Test fun stats() = shot("stats") { StatsScreen(Stats(48, 21_340, 22, 19, 7, listOf(StatRow(maya, 9200, 14), StatRow(dad, 6100, 9), StatRow(Person(people[11], null), 3900, 12), StatRow(Person(null, "+14155550199"), 340, 2), StatRow(Person(people[1], null), 0, 1))), 1, {}, {}, {}) }
    @Test fun searchAll() {
        val s = HomeState(Tab.Favorites).also { it.query = "ma" }; val h = Hit(maya, Act.WhatsApp, "Can we do it tomorrow at the market instead?", System.currentTimeMillis() - 200_000_000); var tapped: Hit? = null
        shot("search") { Home(s, people, recents(), { opened = it }, { _, _ -> }, {}, {}, {}, {}, {}, hits = listOf(h, h.copy(person = dad, kind = Act.Message, text = "Mail came", date = h.date - 5)), onHit = { tapped = it }) }
        rule.onNodeWithText("Mail came").performClick(); assertEquals(dad, tapped?.person); assertNull(opened)
    }
    @Test fun recentsFilter() {
        val s = HomeState(Tab.Recents); shot("recentsfilter", prep = { rule.onNodeWithText("Missed").performClick(); rule.waitForIdle() }) { home(s) }
        rule.onNodeWithText("Dad").assertExists(); rule.onNodeWithText("Mom").assertDoesNotExist()
    }
    @Config(qualifiers = "w844dp-h390dp-land-420dpi") @Test fun landIncoming() = shot("land_incoming") { CallScreen(listOf(line(maya, Call.STATE_RINGING)), Audio(), acts) }
    @Config(qualifiers = "w844dp-h390dp-land-420dpi") @Test fun landOncall() = shot("land_oncall") { CallScreen(listOf(line(maya, Call.STATE_ACTIVE)), Audio(), acts) }
    @Config(qualifiers = "w844dp-h390dp-land-420dpi") @Test fun landHome() = shot("land_home") { home(HomeState(Tab.All)) }
    @Config(qualifiers = "w844dp-h390dp-land-420dpi") @Test fun landKeypad() = shot("land_keypad") { Keypad("4155", {}, people, {}, { _, _ -> }, { _, _ -> }, {}, {}) }
    @Config(qualifiers = "w844dp-h390dp-land-420dpi") @Test fun landTwo() = shot("land_two") { CallScreen(listOf(line(dad, Call.STATE_HOLDING, 2), line(maya, Call.STATE_ACTIVE)), Audio(), acts) }
    @Config(qualifiers = "w844dp-h390dp-land-420dpi") @Test fun landPad() = shot("land_pad") { CallScreen(listOf(line(maya, Call.STATE_ACTIVE)), Audio(), acts, pad = true) }
    @Test fun conference() = shot("conference") { CallScreen(listOf(line(maya, Call.STATE_ACTIVE).copy(conference = true, members = 2, with = listOf("Dad", "Maya"))), Audio(), acts) }
    @Test fun incomingSim() = shot("incoming_sim") { CallScreen(listOf(line(maya, Call.STATE_RINGING).copy(sim = "Partner")), Audio(), acts) }
    @Test fun oncall() = shot("oncall") { CallScreen(listOf(line(maya, Call.STATE_ACTIVE)), Audio(muted = true), acts) }
    @Test fun callpad() = shot("callpad") { CallScreen(listOf(line(maya, Call.STATE_ACTIVE)), Audio(), acts, true) }
    @Test fun twocalls() = shot("twocalls") { CallScreen(listOf(line(dad, Call.STATE_HOLDING, 2), line(maya, Call.STATE_ACTIVE).copy(canMerge = true)), Audio(), acts) }
    @Test fun sim() { val h = android.telecom.PhoneAccountHandle(android.content.ComponentName("a", "b"), "1"); shot("sim") { CallScreen(listOf(line(maya, Call.STATE_SELECT_PHONE_ACCOUNT).copy(sims = listOf(Sim(h, "SIM 1", "Carrier"), Sim(h, "SIM 2", "Carrier 2")))), Audio(), acts) } }
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi") fun smallHome() = shot("small_home") { home(HomeState(Tab.All), true) }
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi") fun smallKeypad() = shot("small_keypad") { Keypad("629", {}, people, {}, { _, _ -> }, { _, _ -> }, {}, {}) }
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi") fun smallTwo() = shot("small_two") { CallScreen(listOf(line(dad, Call.STATE_HOLDING, 2), line(maya, Call.STATE_ACTIVE)), Audio(), acts) }
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi") fun smallIncoming() = shot("small_incoming") { CallScreen(listOf(line(maya, Call.STATE_RINGING)), Audio(), acts) }
}

class ScreensTest : Screens()
/** Every screen again, in the light look. */
class LightScreensTest : Screens("_light", light = true)
/** And with Android's text size turned up. */
class BigTextTest : Screens("_big", scale = 1.5f)
class HugeTextTest : Screens("_huge", scale = 2f)
