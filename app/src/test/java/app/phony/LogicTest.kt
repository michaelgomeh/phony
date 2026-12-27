package app.phony

import android.app.Application
import android.app.Notification
import android.app.Person as APerson
import android.provider.CallLog.Calls
import app.phony.data.*
import app.phony.ui.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LogicTest {
    private val maya = Contact(1, "k1", "Maya Stern", numbers = listOf(Num("(415) 555-0142", "+14155550142", "Mobile"), Num("415 555 0178", "+14155550178", "Work")))
    private val dad = Contact(2, "k2", "Dad", numbers = listOf(Num("+1 212 555 0100", "+12125550100", "Mobile")))

    @Before fun up() { Repo.init(RuntimeEnvironment.getApplication()); Repo.country = "US"; Repo.contacts.value = listOf(dad, maya); Circles.set(Circles.START) }

    @Test fun `same number in any format has one key`() {
        assertEquals("+14155550142", Repo.key("(415) 555-0142")); assertEquals(Repo.key("+1 415-555-0142"), Repo.key("4155550142"))
        assertEquals("mybank", Repo.key("MyBank")); assertEquals("611", Repo.key("611"))
    }

    @Test fun `android and iphone exports are read`() {
        val a = Import.parse("12/25/26, 14:03 - Messages and calls are end-to-end encrypted.\n12/25/26, 14:03 - Maya Stern: Hello: you\nsecond line\n12/25/26, 14:05 - Me: ok")
        assertEquals(2, a.size); assertEquals("Hello: you\nsecond line", a[0].text); assertEquals(LocalDateTime.of(2026, 12, 25, 14, 3), a[0].at)
        val i = Import.parse("[25/12/2026, 2:03:11\u202fPM] Maya Stern: Hi\n[25/12/2026, 12:00:00 AM] Me: night")
        assertEquals(LocalDateTime.of(2026, 12, 25, 14, 3, 11), i[0].at); assertEquals(0, i[1].at.hour)
        assertEquals(3, Import.parse("03/04/26, 10:00 - A: x", monthFirst = true)[0].at.monthValue)
        assertEquals(4, Import.parse("03.04.26, 10:00 - A: x", monthFirst = false)[0].at.monthValue)
        assertEquals("Maya Stern", Import.nameFrom("WhatsApp Chat with Maya Stern.txt"))
    }

    @Test fun `import saves once and knows who wrote`() {
        val c = Import.Chat("Maya Stern", Import.parse("12/25/26, 14:03 - Maya Stern: Hello\n12/25/26, 14:05 - Michael: ok"))
        assertEquals(maya, Import.match(c))
        assertEquals(2, Import.save(c, Person(maya, null))); assertEquals(0, Import.save(c, Person(maya, null)))
        val e = History.load(Person(maya, null))
        assertEquals(listOf("WhatsApp from you", "WhatsApp from Maya"), e.map { it.sub })
    }

    @Test fun `live message that was also imported shows once, repeats stay`() {
        val t = 1_000_000_000L
        val rows = listOf(ChatRow("wa", "Maya Stern", null, "ok", false, t, History.IMPORT), ChatRow("wa", "Maya Stern", null, "ok", false, t + 30_000, History.LIVE),
            ChatRow("wa", "Maya Stern", null, "hey", false, t + 1, History.LIVE), ChatRow("wa", "Maya Stern", null, "hey", false, t + 2, History.LIVE))
        assertEquals(3, History.merge(Person(maya, null), emptyList(), emptyList(), rows).size)
    }

    @Test fun `whatsapp notification becomes history, groups do not`() {
        val c = RuntimeEnvironment.getApplication()
        fun note(group: Boolean) = Notification.Builder(c, "x").setSmallIcon(1).setShortcutId("14155550142@s.whatsapp.net").setStyle(
            Notification.MessagingStyle(APerson.Builder().setName("You").build()).setGroupConversation(group).setConversationTitle(if (group) "Family" else null)
                .addMessage("See you at seven", 5000, APerson.Builder().setName("Maya Stern").build()).addMessage("Great", 6000, null as APerson?)).build()
        val r = ChatListener.read("wa", note(false), 0)
        assertEquals(listOf("See you at seven" to false, "Great" to true), r.map { it.text to it.mine }); assertEquals("+14155550142", r[0].key); assertEquals("Maya Stern", r[0].chat)
        assertTrue(ChatListener.read("wa", note(true), 0).isEmpty())
    }

    @Test fun `calls in a row become one line`() {
        val now = System.currentTimeMillis()
        fun row(n: String, t: Int, d: Long) = CallRow(n, Repo.key(n), t, now - d, 0, null)
        val g = Repo.group(listOf(row("2125550100", Calls.MISSED_TYPE, 1), row("+12125550100", Calls.MISSED_TYPE, 2), row("2125550100", Calls.OUTGOING_TYPE, 3), row("", Calls.MISSED_TYPE, 4)))
        assertEquals(listOf(2, 1, 1), g.map { it.count }); assertEquals("Dad", g[0].person.name); assertTrue(History.recentLine(g[0]).startsWith("Missed twice, ")); assertEquals("Private number", g[2].person.name)
    }

    @Test fun `asks for a number only when needed`() {
        val p = Person(maya, null)
        assertNull(Actions.settled(p, Act.Phone)); assertEquals(dad.numbers[0], Actions.settled(Person(dad, null), Act.Phone))
        Actions.remember(p, Act.Phone, maya.numbers[1]); assertEquals("Work", Actions.settled(p, Act.Phone)?.label); assertNull(Actions.settled(p, Act.Message))
        val chat = Person(maya.copy(chats = listOf(Chat("u", Repo.WA_MIME, Repo.WA, "+14155550142"))), null)
        assertEquals("Mobile", Actions.settled(chat, Act.WhatsApp)?.label)
        // Speaker follows the number picked for Phone, and video goes only where WhatsApp offers it.
        assertEquals("Work", Actions.settled(p, Act.Speaker)?.label)
        val video = Person(maya.copy(chats = listOf(Chat("u", Repo.WA_MIME, Repo.WA, "+14155550142")), videos = listOf(Chat("v", Repo.WA_VIDEO, Repo.WA, "+14155550178"))), null)
        assertEquals("Work", Actions.settled(video, Act.Video)?.label); assertEquals("Mobile", Actions.settled(chat, Act.Video)?.label)
        assertTrue(Actions.choices(p, Act.Email).isEmpty())
        assertEquals("m@x.com", Actions.settled(Person(maya.copy(emails = listOf(Num("m@x.com", "m@x.com", "Home"))), null), Act.Email)?.number)
    }

    @Test fun `circles keep their order and never go empty`() {
        Circles.set(listOf(Act.Telegram, Act.Phone)); Circles.load(); assertEquals(listOf(Act.Telegram, Act.Phone), Circles.shown)
        Circles.set(emptyList()); assertEquals(2, Circles.shown.size); Circles.set(Act.entries.toList()); assertEquals(2, Circles.shown.size)
        Repo.prefs.edit().putString("circles", "Gone,Phone,Phone").commit(); Circles.load(); assertEquals(listOf(Act.Phone), Circles.shown)
    }

    @Test fun `new circles open the right thing`() {
        fun ran(a: Act, p: Person): android.content.Intent { Actions.run(RuntimeEnvironment.getApplication(), p, a, Actions.settled(p, a)!!); return org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity }
        val p = Person(dad.copy(places = listOf(Num("1 Main St, Rome", "x", "Home")), emails = listOf(Num("d@x.com", "d@x.com", "Home"))), null)
        assertEquals("tg://resolve?phone=12125550100", ran(Act.Telegram, p).dataString); assertEquals("https://signal.me/#p/+12125550100", ran(Act.Signal, p).dataString)
        assertEquals("geo:0,0?q=1%20Main%20St%2C%20Rome", ran(Act.Maps, p).dataString); assertEquals("Dad", ran(Act.Calendar, p).getStringExtra("title"))
        assertTrue(Actions.choices(Person(maya, null), Act.Maps).isEmpty())
        val voice = Person(maya.copy(voices = listOf(Chat("content://v/1", Repo.WA_VOICE, Repo.WA, "+14155550178"))), null)
        assertEquals("content://v/1", ran(Act.Voice, voice).let { assertEquals(Repo.WA_VOICE, it.type); it.dataString })
    }

    @Test fun `duplicates are found by name, number and email`() {
        val a = Contact(3, "k3", " maya  stern", numbers = listOf(Num("4155550142", "+14155550142", ""))); val b = Contact(4, "k4", "Papa", numbers = listOf(Num("x", "+12125550100", ""))); val c = Contact(5, "k5", "Zed")
        val d = Dupes.find(listOf(dad, maya, a, b, c))
        assertEquals(listOf("Same name and number" to true, "Same number" to false), d.map { it.why to it.sure }); assertEquals(setOf(1L, 3L), d[0].people.map { it.id }.toSet())
        assertEquals(1, Dupes.find(listOf(dad, maya, a, b, c), setOf(d[0].id)).size); assertTrue(Dupes.find(listOf(dad, maya, c)).isEmpty())
    }

    @Test fun `a number is recognized after the SIM is read late`() {
        val t = org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.telephony.TelephonyManager::class.java))
        t.setSimCountryIso(""); t.setNetworkCountryIso(""); Repo.prefs.edit().putString("country", "IL").commit()
        assertTrue(Repo.findCountry()); assertEquals("IL", Repo.country)
        t.setSimCountryIso("us"); assertTrue(Repo.findCountry()); assertEquals("US", Repo.prefs.getString("country", "")); assertEquals("+14155550142", Repo.key("(415) 555-0142")); assertFalse(Repo.findCountry())
        // Rows saved under the wrong country are put right.
        Repo.db.writableDatabase.execSQL("INSERT INTO calls VALUES('4155550142', 'wrong', 1, 99, 5, NULL)"); Repo.db.rekey(); assertEquals(1, Repo.db.calls(listOf("+14155550142")).size)
    }

    @Test fun `a declined call is not a missed one`() {
        fun row(t: Int, at: Long) = CallRow("2125550100", "+12125550100", t, at, 0, null)
        val now = System.currentTimeMillis() / 86_400_000 * 86_400_000 + 40_000_000
        val r = Repo.group(listOf(row(Calls.MISSED_TYPE, now), row(Calls.REJECTED_TYPE, now - 1), row(Calls.MISSED_TYPE, now - 2), row(Calls.MISSED_TYPE, now - 3)))
        assertEquals(listOf(1, 1, 2), r.map { it.count })
        assertEquals(listOf(true, false), listOf(Calls.MISSED_TYPE, Calls.REJECTED_TYPE).map { app.phony.ui.Filter.Missed.fits(Recent(Person(dad, null), it, 0, 1, null)) }); assertTrue(app.phony.ui.Filter.Incoming.fits(Recent(Person(dad, null), Calls.REJECTED_TYPE, 0, 1, null)))
    }

    @Test fun `a number saved in two copies changes and goes in both`() {
        val f = Field(5, "111", 2, twins = listOf(9)); val old = Draft(1, 10, first = "A", nameId = 3, phones = listOf(f))
        fun ids(l: List<android.content.ContentProviderOperation>) = l.map { (if (it.isDelete) "-" else if (it.isUpdate) "u" else "+") + it.uri.lastPathSegment }
        assertEquals(listOf("-9", "-5"), ids(Store.changes(old, old.copy(phones = emptyList()), null, false)))
        assertEquals(listOf("u9", "u5"), ids(Store.changes(old, old.copy(phones = listOf(f.copy(value = "222"))), null, false)))
        assertEquals(listOf("u5"), ids(Store.changes(old, old.copy(phones = listOf(f.copy(type = 1))), null, false)))
        // A new name must not pull the copies apart.
        assertEquals(listOf("u3", "uaggregation_exceptions"), ids(Store.changes(old.copy(others = listOf(11)), old.copy(first = "B", others = listOf(11)), null, false)))
    }

    @Test fun `forgetting choices forgets the SIM too`() {
        val p = Person(dad, null); assertFalse(Actions.remembers(p)); Repo.prefs.edit().putString("sim:+12125550100", "1").commit()
        assertTrue(Actions.remembers(p)); Actions.forget(p); assertFalse(Actions.remembers(p)); assertNull(Actions.simFor("+12125550100"))
    }

    @Test fun `stats add up`() {
        val now = System.currentTimeMillis()
        fun row(n: String, t: Int, ago: Long, s: Long) = CallRow(n, if (n.isEmpty()) "" else Repo.key(n), t, now - ago, s, null)
        val rows = listOf(row("4155550142", Calls.OUTGOING_TYPE, 10, 60), row("4155550178", Calls.INCOMING_TYPE, 20, 30), row("2125550100", Calls.INCOMING_TYPE, 30, 80), row("2125550100", Calls.MISSED_TYPE, 40, 0), row("", Calls.MISSED_TYPE, 50, 0), row("2125550100", Calls.INCOMING_TYPE, 1_000_000, 999))
        val s = Stats.of(rows, now - 1000) { Person(Repo.byNumber(it), it) }
        assertEquals(listOf(5, 1, 2, 2), listOf(s.calls, s.outgoing, s.incoming, s.missed)); assertEquals(170L, s.seconds)
        // Both of Maya's numbers count as Maya.
        assertEquals(listOf("Maya Stern" to 90L, "Dad" to 80L), s.people.map { it.person.name to it.seconds })
    }

    @Test fun `search finds saved messages, with signs taken literally`() {
        Repo.db.addChats(listOf(ChatRow("wa", "Maya Stern", "+14155550142", "It is 100% sure", false, 5, History.LIVE), ChatRow("wa", "Maya Stern", "+14155550142", "1000 things", false, 6, History.LIVE), ChatRow("wa", "Maya Stern", "+14155550142", "Chat opened from Phony", true, 7, History.OPENED)))
        assertEquals(listOf("It is 100% sure"), History.find("100%").map { it.text }); assertEquals("Maya Stern", History.find("SURE")[0].person.name); assertTrue(History.find("opened from").isEmpty()); assertTrue(History.find("a").isEmpty())
        assertEquals("…with a very long start", History.around("something with a very long start", "very").let { "…with a very long start".takeIf { _ -> it.startsWith("…") && "very long start" in it } })
    }

    @Test fun `keypad and search find people`() {
        assertEquals("Maya Stern", dialMatches(listOf(dad, maya), "629")[0].first.name); assertEquals("Work", dialMatches(listOf(dad, maya), "0178")[0].second.label)
        assertEquals(listOf("Maya Stern"), search(listOf(dad, maya), "ster").map { it.name }); assertEquals(listOf("Dad"), search(listOf(dad, maya), "212").map { it.name })
        assertEquals("MS", initials("Maya Stern")); assertEquals("D", initials("Dad"))
    }

    @Test fun `editor changes only what changed`() {
        val old = Draft(1, 10, Acct("a@gmail.com", Acct.GOOGLE), first = "Maya", last = "Stern", nameId = 5, phones = listOf(Field(6, "1", 2), Field(7, "2", 3)))
        assertEquals(0, Store.changes(old, old, null, false).size)
        val ops = Store.changes(old, old.copy(last = "Roth", phones = listOf(Field(6, "11", 2), Field(null, "3", 1))), byteArrayOf(1), false)
        // name, removed number, changed number, new number, old photo out, new photo in
        assertEquals(6, ops.size)
        val new = Store.changes(null, Draft(account = Acct("a@gmail.com", Acct.GOOGLE), first = "Ann", phones = listOf(Field(null, "5", 2), Field(null, "", 1))), null, false)
        assertEquals(3, new.size); assertTrue(new[0].isInsert)
    }

    @Test fun keptPeopleComeBackTheSame() {
        val c = Contact(7, "k", "Zoë שלום", true, "content://p", null, listOf(Num("+1 415 555 0101", "+14155550101", "Mobile", true)), listOf(Chat("u", "m", "p", "k")), listOf(Chat("u2", "m", "p", "k")), listOf(Num("a@b.c", "a@b.c", "Home")), emptyList(), listOf(Num("1 Main St", "1 main st", "Home")))
        Snapshot.write(listOf(c, dad)); assertEquals(listOf(c, dad), Snapshot.read())
        // Numbers are written differently per country, so another country's copy is of no use.
        Repo.country = "IL"; assertNull(Snapshot.read()); Repo.country = "US"
        Snapshot.forget(); assertNull(Snapshot.read())
    }
    @Test fun initialsPreferLetters() { assertEquals("MS", initials("Maya Stern")); assertEquals("DC", initials("Dan Cohen 2")); assertEquals("1", initials("100")) }

    @Test fun `Recents shows the last message received from each person that day`() {
        val noon = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() - 12 * 3_600_000
        fun row(text: String, at: Long, mine: Boolean = false, src: String = History.LIVE, chat: String = "Dad", key: String? = "+12125550100") = ChatRow("wa", chat, key, text, mine, noon + at, src)
        Repo.db.addChats(listOf(row("hey", 0), row("when do you come", 1), row("my reply", 2, true), row("exported", 3, src = History.IMPORT), row("Chat opened from Phony", 4, true, History.OPENED), row("Missed voice call", 5, src = History.CALL),
            row("the day before", -86_400_000), row("table is ready", 6, chat = "Blue Door Cafe", key = null)))
        val r = History.talks()
        assertEquals(listOf("Blue Door Cafe" to "table is ready", "Dad" to "when do you come", "Dad" to "the day before"), r.map { it.person.name to it.note!!.text })
        assertEquals(dad, r[1].person.contact); assertEquals("WhatsApp, yesterday", History.noteLine(r[1]))
    }
}
