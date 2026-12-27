package app.phony

import android.Manifest
import android.accounts.AccountManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Intents.Insert
import android.provider.Settings
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import app.phony.call.CallActivity
import app.phony.call.Calls
import app.phony.call.Missed
import androidx.compose.foundation.layout.padding
import app.phony.data.*
import app.phony.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Welcome : Screen
    data object Setup : Screen
    data object Home : Screen
    data object EditFavorites : Screen
    data object CirclesOf : Screen
    data object DupesOf : Screen
    data object Privacy : Screen
    class StatsOf : Screen { var period by mutableIntStateOf(1) }
    class Keypad(num: String) : Screen { var num by mutableStateOf(num) }
    class PersonOf(val contactId: Long?, val number: String?, val start: Act? = null) : Screen {
        /** Who this was last time, in case saving or merging gave them another id. */
        var last: Contact? = null
    }
    class Edit(val s: EditState) : Screen
    class CropTo(val b: Bitmap, val s: EditState) : Screen
    /** A shared WhatsApp chat that needs a person. */
    class ImportFor(val chat: Import.Chat) : Screen
}

class MainActivity : ComponentActivity() {
    private val stack = mutableStateListOf<Screen>()
    private val home = HomeState()
    private var menu by mutableStateOf(false)
    private var wipe by mutableStateOf(false)
    private var looks by mutableStateOf(false)
    /** The person that a home screen icon is being made for. */
    private var pin by mutableStateOf<Person?>(null)
    private var askPin by mutableStateOf<Pair<Person, Act>?>(null)
    private var ask by mutableStateOf<Pair<Person, Act>?>(null)
    private var more by mutableStateOf<Person?>(null)
    private var clear by mutableStateOf<Person?>(null)
    private var accounts by mutableStateOf<List<Acct>>(emptyList())
    private var tick by mutableIntStateOf(0)
    private var shot: Uri? = null

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        // Once Android stops asking, only App info can turn a permission on.
        if (res.isNotEmpty() && res.none { it.value } && res.keys.none { shouldShowRequestPermissionRationale(it) }) appInfo()
        changed()
    }
    private val any = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { changed() }
    private val pickAccount = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val n = r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME); val t = r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE)
        if (n != null && t != null) editing()?.let { it.d = it.d.copy(account = Acct(n, t)); accounts = (accounts + Acct(n, t)).distinct() }
    }
    private val gallery = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::crop) }
    private val background = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { Backdrop.set(applicationContext, decode(applicationContext, u)!!) } }.onFailure { Actions.toast(this@MainActivity, "Could not open this picture") }
        }
    }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) shot?.let(::crop) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        stack += if (Repo.canContacts || Repo.prefs.getBoolean("started", false)) Screen.Home else Screen.Welcome
        if (b == null) handle(intent)
        lifecycleScope.launch(Dispatchers.IO) { runCatching { Backdrop.load(applicationContext) } }
        setContent { Looked { Popup(open, { if (stack.none { it is Screen.Edit && (it.s.changed || it.s.saving) || it is Screen.ImportFor }) open = false }, ::gone) { Root() } } }
    }
    private var smsWatched = false
    private val smsWatch = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) { History.newTexts(); Repo.heard() } }
    override fun onDestroy() { super.onDestroy(); History.newTexts(); contentResolver.unregisterContentObserver(smsWatch) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); open = true; handle(i) }
    override fun onResume() { super.onResume(); waiting = false; Repo.seen = true; changed(false) }
    override fun onPause() { super.onPause(); Repo.seen = false }
    private fun changed(all: Boolean = true) {
        // Android refuses to report on texts until reading them is allowed.
        if (!smsWatched && Repo.canSms) smsWatched = runCatching { contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, smsWatch) }.isSuccess
        tick++; if (all) Repo.refresh() else Repo.wake()
    }

    // region Requests from other apps

    private fun go(s: Screen) { stack += s }
    private fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else open = false }

    // Phony is a pop-up: leaving it closes it. Calls and messages reach it through services that Android starts by itself.
    private var open by mutableStateOf(true)
    /** Another screen was opened for an answer, such as the picture picker. */
    private var waiting = false
    /** Work that would be lost, or a visit to Settings that comes back here. */
    private fun busy() = waiting || stack.any { it is Screen.Edit && (it.s.changed || it.s.saving) || it is Screen.ImportFor || it == Screen.Setup || it == Screen.Welcome }
    @Deprecated("Deprecated in Java") override fun startActivityForResult(i: Intent, code: Int, o: Bundle?) { waiting = true; @Suppress("DEPRECATION") super.startActivityForResult(i, code, o) }
    private fun allow(p: Array<String>) { waiting = true; perms.launch(p) }
    /** Home or Recents was pressed. Closing now keeps Phony out of the list of recent apps. */
    override fun onUserLeaveHint() { super.onUserLeaveHint(); if (!busy()) gone() }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations && !busy()) gone() }
    @Suppress("DEPRECATION") private fun gone() { if (!isFinishing) { finishAndRemoveTask(); overridePendingTransition(0, 0) } }
    private fun editing() = (stack.lastOrNull { it is Screen.Edit } as? Screen.Edit)?.s

    private fun handle(i: Intent) {
        val type = i.type
        when (i.action) {
            Intent.ACTION_DIAL, Intent.ACTION_VIEW -> when {
                i.data?.scheme == "tel" || i.action == Intent.ACTION_DIAL -> { root(); go(Screen.Keypad(i.data?.schemeSpecificPart.orEmpty().filter { it.isDigit() || it in "+*#,;" })) }
                type == "vnd.android.cursor.dir/calls" || i.data?.authority == "call_log" -> { root(); home.tab = Tab.Recents }
                else -> contactId(i.data) { id -> root(); go(Screen.PersonOf(id, null)) }
            }
            Intent.ACTION_EDIT -> contactId(i.data) { id -> root(); edit(id) }
            Intent.ACTION_INSERT, Intent.ACTION_INSERT_OR_EDIT -> { root(); newContact(i.getStringExtra(Insert.PHONE).orEmpty(), i.getStringExtra(Insert.NAME).orEmpty(), i.getStringExtra(Insert.EMAIL).orEmpty()) }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = if (i.action == Intent.ACTION_SEND) listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)) else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                import(uris)
            }
        }
    }
    private fun root() { stack.clear(); stack += Screen.Home; ask = null; more = null; clear = null; menu = false; looks = false; wipe = false; pin = null; askPin = null }

    private fun contactId(u: Uri?, then: (Long) -> Unit) {
        if (u == null || !Repo.canContacts) return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { contentResolver.query(u, arrayOf(Contacts._ID), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else null } }.getOrNull() }?.let(then)
        }
    }

    private fun import(uris: List<Uri>) {
        lifecycleScope.launch {
            val chat = withContext(Dispatchers.IO) { runCatching { Import.read(this@MainActivity, uris) }.getOrNull() }
            when {
                chat == null -> Actions.toast(this@MainActivity, "This file is not a WhatsApp chat export")
                chat.senders.size > 2 -> Actions.toast(this@MainActivity, "This is a group chat. Phony keeps one-to-one chats only")
                else -> {
                    if (Repo.contacts.value == null && Repo.canContacts) Repo.contacts.value = withContext(Dispatchers.IO) { Repo.loadContacts() }
                    root()
                    val c = Import.match(chat)
                    if (c != null) finishImport(chat, c) else go(Screen.ImportFor(chat))
                }
            }
        }
    }
    private fun finishImport(chat: Import.Chat, c: Contact) {
        lifecycleScope.launch {
            if (c.numbers.isEmpty()) { Actions.toast(this@MainActivity, "Add a number for ${c.name} first"); return@launch }
            val n = withContext(Dispatchers.IO) { Import.save(chat, Person(c, null)) }
            root(); go(Screen.PersonOf(c.id, null))
            Actions.toast(this@MainActivity, if (n == 0) "These messages were already here" else "Added $n WhatsApp messages")
        }
    }
    // endregion

    // region Actions

    private fun act(p: Person, a: Act) {
        val all = Actions.choices(p, a)
        val n = Actions.settled(p, a)
        when {
            all.isEmpty() -> Actions.toast(this, lacks(p, a) ?: if (p.contact == null) "This number is private" else "No number saved for ${p.first}")
            n != null -> run(p, a, n)
            else -> ask = p to a
        }
    }
    /** Opens the chat that a message in Recents is from. */
    private fun talk(r: Recent) {
        val a = r.note?.act ?: return; val p = r.person
        val n = p.number?.let { k -> p.numbers.firstOrNull { it.key == Repo.key(k) } ?: Num(k, Repo.key(k), "") }
        when {
            // A sender such as a bank has a name in place of a number, and can't be written to.
            n != null && n.key.none { it.isDigit() } -> Actions.openApp(this, a)
            n != null && a == Act.WhatsApp -> Actions.whatsapp(this, p, n, false)
            n != null -> run(p, a, n)
            p.contact != null -> act(p, a)
            else -> { Actions.openApp(this, a); Actions.toast(this, "Save ${p.name} as a contact to open this chat directly") }
        }
    }
    private fun lacks(p: Person, a: Act) = when (a) { Act.Email -> "No email saved for ${p.first}"; Act.Maps -> "No address saved for ${p.first}"; else -> null }
    private fun toHome(p: Person, a: Act, n: Num) { if (!Shortcuts.pin(p, a, n)) Actions.toast(this, "This home screen can’t add icons from apps") }
    private fun run(p: Person, a: Act, n: Num) {
        if ((a.base == Act.Phone || a == Act.Video || a == Act.Voice) && !Repo.can(Manifest.permission.CALL_PHONE)) { allow(arrayOf(Manifest.permission.CALL_PHONE)); return }
        Actions.run(this, p, a, n)
    }

    private fun newContact(phone: String = "", name: String = "", email: String = "") {
        lifecycleScope.launch {
            val (acct, list) = withContext(Dispatchers.IO) { Store.defaultAccount() to Store.googleAccounts() }
            accounts = list
            go(Screen.Edit(EditState(null, Draft(account = acct, first = name.substringBeforeLast(' '), last = if (' ' in name) name.substringAfterLast(' ') else "",
                phones = if (phone.isEmpty()) emptyList() else listOf(Field(null, phone, 2)), emails = if (email.isEmpty()) emptyList() else listOf(Field(null, email, 1))))))
        }
    }
    private fun edit(id: Long) {
        lifecycleScope.launch {
            val d = withContext(Dispatchers.IO) { accounts = Store.googleAccounts(); runCatching { Store.load(id) }.onFailure { android.util.Log.e("Phony", "load", it) }.getOrNull() }
            if (d == null) Actions.toast(this@MainActivity, "Could not open this contact") else go(Screen.Edit(EditState(d, d)))
        }
    }
    private fun save(s: EditState) {
        s.saving = true
        lifecycleScope.launch {
            val id = withContext(Dispatchers.IO) { runCatching { Store.save(s.old, s.d, s.jpeg(), s.dropPhoto).also { Repo.contacts.value = Repo.loadContacts(); forgetPhotos() } } }
            s.saving = false
            id.onFailure { android.util.Log.e("Phony", "save", it); Actions.toast(this@MainActivity, "Could not save. Nothing was changed.") }
                .onSuccess { back(); val top = stack.last(); if (it != null && (s.old == null || top is Screen.PersonOf && top.contactId != it)) { if (s.old != null) stack.removeAt(stack.lastIndex); go(Screen.PersonOf(it, null)) } }
        }
    }
    private fun crop(u: Uri) {
        val s = editing() ?: return
        lifecycleScope.launch {
            val b = withContext(Dispatchers.IO) { decode(this@MainActivity, u) }
            if (b == null) Actions.toast(this@MainActivity, "Could not open this picture") else go(Screen.CropTo(b, s))
        }
    }
    private fun takePhoto() {
        val f = File(cacheDir, "photos").apply { mkdirs() }.let { File(it, "new.jpg") }
        shot = FileProvider.getUriForFile(this, "$packageName.files", f)
        runCatching { camera.launch(shot!!) }.onFailure { Actions.toast(this, "No camera app found") }
    }
    /** Finishes even when Phony is closed right after. */
    private fun work(f: () -> Unit) { Repo.scope.launch(Dispatchers.IO) { runCatching(f).onFailure { android.util.Log.e("Phony", "work", it) }; Repo.refresh() } }

    private fun share(c: Contact) = Actions.open(this, Intent.createChooser(Intent(Intent.ACTION_SEND).setType(Contacts.CONTENT_VCARD_TYPE)
        .putExtra(Intent.EXTRA_STREAM, Uri.withAppendedPath(Contacts.CONTENT_VCARD_URI, c.lookup)), null), "Nothing to share with")
    // endregion

    // region Set up

    private fun appInfo() = Actions.open(this, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)), "Open Settings, Apps, Phony")
    private fun settings(action: String, uri: Uri? = null) { runCatching { any.launch(Intent(action, uri)) }.onFailure { appInfo() } }

    private fun steps(): List<Step> = buildList {
        val people = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS, Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG, Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
        if (BuildConfig.PLAY) { playSteps(); return@buildList }
        add(Step("Contacts and calls", "Shows your people and saves changes to Google.", people.all(Repo::can)) { allow(people) })
        add(Step("Phone app", "Makes Phony answer and place your calls.", Repo.isPhoneApp) {
            val r = getSystemService(RoleManager::class.java)
            if (r?.isRoleAvailable(RoleManager.ROLE_DIALER) == true) any.launch(r.createRequestRoleIntent(RoleManager.ROLE_DIALER)) else settings(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        })
        add(Step("Messages", "Shows texts in Recents and in each person’s history.", Repo.canSms, true) { allow(arrayOf(Manifest.permission.READ_SMS)) })
        add(Step("WhatsApp history", "Shows the WhatsApp messages you get in Recents and in each person’s history, from now on. Older chats can be added with Export chat in WhatsApp.", listening(), true) {
            val me = ComponentName(this@MainActivity, ChatListener::class.java)
            if (Build.VERSION.SDK_INT >= 30) runCatching { any.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString())) }.onFailure { settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
            else settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        })
        add(alerts())
    }
    private fun alerts(): Step {
        val nm = getSystemService(NotificationManager::class.java)
        return Step("Call alerts", "Shows incoming calls, also on the lock screen.", nm.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent())) {
            when {
                Build.VERSION.SDK_INT >= 33 && !Repo.can(Manifest.permission.POST_NOTIFICATIONS) -> allow(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                !nm.areNotificationsEnabled() -> any.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                Build.VERSION.SDK_INT >= 34 -> settings(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", packageName, null))
            }
        }
    }
    /** Google Play wants the phone app role before the call log, and a word on what is read and why before each request. */
    private fun MutableList<Step>.playSteps() {
        val people = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
        add(Step("Contacts", "Phony reads your contacts to show them, and changes them when you edit. They stay in Android’s contacts.", people.all(Repo::can)) { allow(people) })
        val role = { any.launch(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_DIALER)) }
        add(Step("Phone app", "Makes Phony answer and place your calls.", Repo.isPhoneApp) { runCatching(role).onFailure { settings(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) } })
        val calls = arrayOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG, Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
        add(Step("Call history", "Phony reads your call log to show recent calls and each person’s calls, and keeps a copy on this phone. Nothing is sent anywhere. Needs Phony to be the phone app.", Repo.isPhoneApp && calls.all(Repo::can)) {
            if (Repo.isPhoneApp) allow(calls) else runCatching(role).onFailure { settings(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) }
        })
        add(alerts())
    }
    private fun listening() = !BuildConfig.PLAY && getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(this, ChatListener::class.java))
    // endregion

    @Composable
    private fun Root() {
        val contacts by Repo.contacts.collectAsState()
        val recents by Repo.recents.collectAsState()
        val lines by Calls.lines.collectAsState()
        val hist by Repo.historyTick.collectAsState()
        fun person(s: Screen.PersonOf): Person? {
            if (s.contactId == null) return Person(Repo.byNumber(s.number), s.number)
            val all = contacts ?: return null
            val c = all.firstOrNull { it.id == s.contactId } ?: s.last?.let { l -> all.firstOrNull { it.lookup == l.lookup } ?: l.numbers.firstNotNullOfOrNull { Repo.byNumber(it.number) } }
            return if (c != null) { s.last = c; Person(c, null) } else (s.number ?: s.last?.numbers?.firstOrNull()?.number)?.let { Person(null, it) }
        }
        fun open(p: Person) = go(Screen.PersonOf(p.contact?.id, p.number))
        // The list keeps moving to the back until it is the last screen left.
        BackHandler(enabled = stack.size > 1 || home.query.isNotEmpty()) { if (stack.size == 1) home.query = "" else back() }
        Pages(stack.last(), stack.size) { s -> when (s) {
            Screen.Welcome -> Welcome { Repo.prefs.edit().putBoolean("started", true).apply(); stack.clear(); stack += Screen.Home; go(Screen.Setup) }
            Screen.Setup -> { val steps = remember(tick) { steps() }; Setup(steps, Build.VERSION.SDK_INT >= 33 && !BuildConfig.PLAY, ::appInfo) { root() } }
            Screen.Home -> Backed { val hits by produceState(emptyList<Hit>(), home.query, hist) { if (home.query.isBlank()) value = emptyList() else { delay(200); value = withContext(Dispatchers.IO) { runCatching { History.find(home.query) }.onFailure { android.util.Log.e("Phony", "find", it) }.getOrDefault(emptyList()) } } }
                Home(home, contacts, recents, ::open, ::act, { menu = true }, { go(Screen.EditFavorites) }, { newContact() }, { go(Screen.Keypad("")) }, { go(Screen.Setup) }, remember(tick) { Repo.canContacts && steps().any { !it.done && !it.extra } },
                lines.firstOrNull { it.ended == null }?.person?.first, { startActivity(Intent(this, CallActivity::class.java)) }, { a ->
                if (a.base == Act.Phone) { home.tab = Tab.Recents; home.query = "" } else Actions.openApp(this, a)
            }, hits, { h -> go(Screen.PersonOf(h.person.contact?.id, h.person.number, h.kind)) }, ::talk) }
            Screen.EditFavorites -> EditFavorites(contacts.orEmpty(), { c, on -> Repo.contacts.value = contacts?.map { if (it.id == c.id) it.copy(starred = on) else it }; work { Store.star(c, on) } }, ::back)
            Screen.CirclesOf -> CirclesScreen(Circles.shown, Circles::set, ::back)
            Screen.DupesOf -> {
                var look by remember { mutableIntStateOf(0) }
                val found by produceState<List<Dupe>?>(null, contacts, look) { value = contacts?.let { l -> withContext(Dispatchers.Default) { Dupes.find(l, Dupes.ignored()) } } }
                DupesScreen(found, { l -> lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { runCatching { l.forEach { Store.merge(it.people) }; Repo.contacts.value = Repo.loadContacts() }.onFailure { android.util.Log.e("Phony", "merge", it) }.isSuccess }
                    Actions.toast(this@MainActivity, if (!ok) "Could not merge all of them" else if (l.size == 1) "Merged" else "Merged ${l.size} people")
                } }, { Dupes.ignore(it); look++ }, ::back)
            }
            Screen.Privacy -> PrivacyScreen(remember { resources.getIdentifier("privacy", "raw", packageName).let { if (it == 0) "" else resources.openRawResource(it).bufferedReader().readText() } }, ::back)
            is Screen.StatsOf -> {
                val st by produceState<Stats?>(null, s.period, contacts, recents) { value = withContext(Dispatchers.IO) { runCatching { Stats.load(PERIODS[s.period].second) }.onFailure { android.util.Log.e("Phony", "stats", it) }.getOrNull() } }
                StatsScreen(st, s.period, { s.period = it }, ::open, ::back)
            }
            is Screen.Keypad -> Backed { Keypad(s.num, { v -> if (!Actions.secretCode(this, v)) s.num = v else s.num = "" }, contacts.orEmpty(), ::back, { a, n ->
                if (n.isNotEmpty()) act(Person(null, n), a) else recents.firstOrNull { it.note == null && it.person.number != null }?.person?.number?.let { s.num = it }
            }, { c, n -> run(Person(c, null), Act.Phone, n) }, { newContact(it) }, { Actions.voicemail(this) }) }
            is Screen.PersonOf -> {
                val p = person(s)
                if (p == null) { if (contacts != null) LaunchedEffect(s) { if (stack.last() == s) back() }; return@Pages }
                val events by produceState<List<Event>?>(null, p, hist, tick) { value = withContext(Dispatchers.IO) { runCatching { History.load(p) }.onFailure { android.util.Log.e("Phony", "history", it) }.getOrDefault(emptyList()) } }
                key(s) { PersonPage(p, events, remember(tick) { listening() }, ::back, { act(p, it) }, { on -> p.contact?.let { c -> Repo.contacts.value = contacts?.map { if (it.id == c.id) it.copy(starred = on) else it }; work { Store.star(c, on) } } },
                    { p.contact?.let { edit(it.id) } }, { newContact(p.number.orEmpty()) }, { more = p }, { go(Screen.Setup) }, s.start) }
            }
            is Screen.Edit -> Editor(s.s, accounts, remember(s.s.d.account, tick) { Store.syncOff(s.s.d.account) }, ::back, { save(s.s) }, {
                val c = contacts?.firstOrNull { it.id == s.s.d.contactId }
                if (c != null) work { Store.delete(c) }
                root()
            }, { gallery.launch(PickVisualMediaRequest(ImageOnly)) }, ::takePhoto, {
                pickAccount.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf(Acct.GOOGLE), null, null, null, null))
            }, { settings(Settings.ACTION_SYNC_SETTINGS) })
            is Screen.CropTo -> Crop(s.b, ::back) { s.s.photo = it; s.s.dropPhoto = false; back() }
            is Screen.ImportFor -> PickList("Whose chat is this?", contacts.orEmpty().filter { it.numbers.isNotEmpty() }, ::back) { finishImport(s.chat, it) }
        } }
        // Looking at the calls counts as having seen the missed ones.
        if (stack.last() == Screen.Home && home.tab == Tab.Recents) LaunchedEffect(tick, recents) { withContext(Dispatchers.IO) { runCatching { Missed.seen(null) } } }
        if (looks) Sheet({ looks = false }) {
            SheetTitle("Look")
            Look.NAMES.forEachIndexed { i, n -> Option(n, right = { if (Look.choice == i) Ic(I.check, 24, C.ink) }) { looks = false; Look.choose(i) } }
            SheetCancel { looks = false }
        }
        if (menu) Sheet({ menu = false }) {
            SheetTitle("Phony")
            Option("Edit favorites") { menu = false; go(Screen.EditFavorites) }
            Option("Circles", "Choose which to show, and their order") { menu = false; go(Screen.CirclesOf) }
            Option("Call stats") { menu = false; go(Screen.StatsOf()) }
            Option("Merge duplicates", "Finds contacts saved twice") { menu = false; go(Screen.DupesOf) }
            Option("Look", Look.NAMES[Look.choice]) { menu = false; looks = true }
            Option(if (Backdrop.pic == null) "Background image" else "Change background image", "Choose a picture from your phone") { menu = false; background.launch(PickVisualMediaRequest(ImageOnly)) }
            if (Backdrop.pic != null) Option("Remove background image") { menu = false; Backdrop.clear(applicationContext) }
            Option("Set up", if (BuildConfig.PLAY) "Permissions and phone app" else "Permissions, phone app and WhatsApp history") { menu = false; go(Screen.Setup) }
            if (BuildConfig.PLAY) {
                Option("Delete saved history", "Calls and imported chats that Phony keeps") { menu = false; wipe = true }
                Option("Privacy policy") { menu = false; go(Screen.Privacy) }
            }
            SheetCancel { menu = false }
        }
        if (wipe) Sheet({ wipe = false }) {
            SheetTitle("Delete saved history?")
            T("Phony’s copy of your calls and the chats you imported are deleted for good. Your contacts and Android’s own call log stay.", 17, androidx.compose.ui.Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), color = C.ink, lines = 9)
            Big("Delete history", bg = C.danger, fg = C.white) { wipe = false; work { Repo.db.forgetAll() } }
            SheetCancel { wipe = false }
        }
        ask?.let { (p, a) -> NumberSheet(p, a, Actions.choices(p, a), { ask = null }) { n, keep -> ask = null; if (keep && p.contact != null) Actions.remember(p, a, n); run(p, a, n) } }
        more?.let { p ->
            val close = { more = null }
            val blocked by produceState<Boolean?>(null, p) { value = withContext(Dispatchers.IO) { p.numbers.isNotEmpty() && p.numbers.all { Store.isBlocked(it.number) } } }
            val split by produceState(false, p) { value = p.contact?.let { withContext(Dispatchers.IO) { runCatching { Store.canSplit(it) }.getOrDefault(false) } } ?: false }
            Sheet(close) {
                SheetTitle(p.name)
                p.contact?.let { c ->
                    Option("Add to home screen", "One tap to reach ${p.first}") { close(); pin = p }
                    if (split) Option("Separate merged contacts") { close(); work { Store.split(c) }; root() }
                    Option("Share contact") { close(); share(c) }
                    if (Actions.remembers(p)) Option("Ask which number and SIM again", "Forgets the choices for ${p.first}") { close(); Actions.forget(p) }
                }
                if (p.numbers.isNotEmpty()) {
                    if (Repo.isPhoneApp) Option(if (blocked == true) "Unblock" else "Block", if (blocked == true) null else "Calls and texts from ${p.first} won’t reach you") { close(); work { Store.block(p.numbers.map { it.number }, blocked != true) }; Actions.toast(this@MainActivity, if (blocked == true) "Unblocked" else "Blocked") }
                    Option("Clear call history") { close(); clear = p }
                }
                SheetCancel(onClick = close)
            }
        }
        pin?.let { p ->
            Sheet({ pin = null }) {
                SheetTitle("Add to home screen")
                Circles.shown.filter { Actions.choices(p, it).isNotEmpty() }.forEach { a ->
                    Option("${a.verb} ${p.first}", left = { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(40.dp).clip(CircleShape).background(a.color), Alignment.Center) { Ic(a.icon, 21, C.ink) } }) { pin = null; val n = Actions.settled(p, a); if (n != null) toHome(p, a, n) else askPin = p to a }
                }
                SheetCancel { pin = null }
            }
        }
        askPin?.let { (p, a) -> NumberSheet(p, a, Actions.choices(p, a), { askPin = null }, false) { n, _ -> askPin = null; toHome(p, a, n) } }
        clear?.let { p ->
            Sheet({ clear = null }) {
                SheetTitle("Clear calls with ${p.name}?")
                T("They are deleted from this phone for good. Messages stay.", 17, androidx.compose.ui.Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), color = C.ink, lines = 3)
                Big("Clear calls", bg = C.danger, fg = C.white) { clear = null; work { Store.clearCalls(p.numbers.map { it.key }.toSet()) } }
                SheetCancel { clear = null }
            }
        }
    }
}
