package app.phony.data

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.provider.CalendarContract.Events
import android.provider.Telephony
import android.telephony.TelephonyManager
import android.util.Log
import android.widget.Toast
import app.phony.ui.Act
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object Actions {
    private const val SIGNAL = "org.thoughtcrime.securesms"
    private const val TELEGRAM = "org.telegram.messenger"
    /** Numbers, or email addresses, that this action can use. WhatsApp keeps only those known to be on WhatsApp, when any are. */
    fun choices(p: Person, a: Act): List<Num> {
        when (a) {
            Act.Email -> return p.contact?.emails.orEmpty()
            Act.Maps -> return p.contact?.places.orEmpty()
            Act.Calendar -> return listOf(Num(p.contact?.emails?.firstOrNull()?.number ?: p.number.orEmpty(), "", ""))
            else -> if (a.base != Act.WhatsApp) return p.numbers
        }
        val calls = rows(p, a).map { it.key }.toSet(); val chats = p.contact?.chats.orEmpty().map { it.key }.toSet()
        return p.numbers.filter { it.key in calls }.ifEmpty { p.numbers.filter { it.key in chats } }.ifEmpty { p.numbers }
    }
    /** What WhatsApp adds to a saved contact for this kind of call. */
    private fun rows(p: Person, a: Act) = when (a) { Act.Video -> p.contact?.videos; Act.Voice -> p.contact?.voices; else -> null }.orEmpty()

    private fun slot(p: Person, a: Act) = "num:${p.contact?.lookup}:${a.base.name}"
    /** The number to use without asking, if there is one. */
    fun settled(p: Person, a: Act): Num? {
        val all = choices(p, a)
        if (all.size <= 1) return all.firstOrNull()
        val kept = Repo.prefs.getString(slot(p, a), null)
        return all.firstOrNull { it.key == kept } ?: all.firstOrNull { it.main && a.base != Act.WhatsApp }
    }
    fun remember(p: Person, a: Act, n: Num) = Repo.prefs.edit().putString(slot(p, a), n.key).apply()
    fun forget(p: Person) = Repo.prefs.edit().apply { Act.entries.forEach { remove(slot(p, it)) }; p.numbers.forEach { remove("sim:${it.key}") } }.apply()
    /** True when Phony remembers a number or a SIM for this person. */
    fun remembers(p: Person) = Act.entries.any { choices(p, it).size > 1 && Repo.prefs.contains(slot(p, it)) } || p.numbers.any { simFor(it.key) != null }

    fun run(c: Context, p: Person, a: Act, n: Num) = when (a) {
        Act.Phone -> call(c, n.number)
        Act.Speaker -> call(c, n.number, true)
        Act.WhatsApp -> whatsapp(c, p, n)
        Act.Voice, Act.Video -> waCall(c, p, n, a)
        Act.Telegram -> open(c, Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?phone=${n.key.filter { it.isDigit() }}")), "Telegram is not installed")
        Act.Signal -> open(c, Intent(Intent.ACTION_VIEW, Uri.parse("https://signal.me/#p/${n.key}")).setPackage(SIGNAL), "Signal is not installed")
        Act.Maps -> open(c, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(n.number)}")), "No maps app found")
        Act.Calendar -> open(c, Intent(Intent.ACTION_INSERT, Events.CONTENT_URI).putExtra(Events.TITLE, p.name).apply { p.contact?.emails?.firstOrNull()?.let { putExtra(Intent.EXTRA_EMAIL, arrayOf(it.number)) } }, "No calendar app found")
        Act.Email -> open(c, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", n.number, null)), "No email app found")
        Act.Message -> open(c, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", n.number, null)), "No messages app found")
    }

    fun call(c: Context, number: String, speaker: Boolean = false) {
        val uri = Uri.fromParts("tel", number, null)
        if (!Repo.can(Manifest.permission.CALL_PHONE)) { toast(c, "Allow phone calls in Set up first"); return }
        try { c.getSystemService(TelecomManager::class.java).placeCall(uri, Bundle().apply { if (speaker) putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true) }) }
        catch (e: SecurityException) { Log.e("Phony", "call", e); toast(c, "Android did not allow this call") }
    }

    fun voicemail(c: Context) {
        val n = runCatching { c.getSystemService(TelephonyManager::class.java).voiceMailNumber }.getOrNull()
        if (n.isNullOrEmpty()) toast(c, "No voicemail number is set") else call(c, n)
    }

    /** Codes such as *#*#4636#*#* are handled by Android, not dialed. */
    fun secretCode(c: Context, s: String): Boolean {
        // Android keeps the phone's own number (IMEI) from apps, and shows it in About phone.
        if (s == "*#06#") { open(c, Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS), "Open Settings, About phone, to see the IMEI"); return true }
        val code = Regex("""^\*#\*#(\d+)#\*#\*$""").find(s)?.groupValues?.get(1) ?: return false
        return runCatching { c.getSystemService(TelephonyManager::class.java).sendDialerSpecialCode(code) }.isSuccess
    }

    /** WhatsApp only starts a call through the row it adds to a saved contact. For anyone else, the chat is as close as it gets. */
    private fun waCall(c: Context, p: Person, n: Num, a: Act) {
        val row = rows(p, a).firstOrNull { it.key == n.key }; val kind = if (a == Act.Video) "video" else "call"
        if (row != null && start(c, Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(row.uri), row.mime).setPackage(row.pkg))) kept(p, n, if (a == Act.Video) "Video call started from Phony" else "Voice call started from Phony")
        else if (whatsapp(c, p, n)) toast(c, "Tap the $kind button in WhatsApp to call ${p.first}")
    }
    private fun kept(p: Person, n: Num, what: String) {
        Repo.scope.launch(Dispatchers.IO) {
            Repo.db.addChats(listOf(ChatRow("wa", p.name, n.key, what, true, System.currentTimeMillis(), History.OPENED)))
            Repo.historyTick.value++
        }
    }

    fun whatsapp(c: Context, p: Person, n: Num, note: Boolean = true): Boolean {
        val chat = p.contact?.chats?.firstOrNull { it.key == n.key }
        val digits = n.key.filter { it.isDigit() }
        val web = Uri.parse("https://wa.me/$digits")
        val tries = listOfNotNull(
            chat?.let { Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(it.uri), it.mime).setPackage(it.pkg) },
            Intent(Intent.ACTION_VIEW, web).setPackage(Repo.WA), Intent(Intent.ACTION_VIEW, web).setPackage(Repo.WAB),
        )
        val ok = tries.any { start(c, it) }
        if (ok) { if (note) kept(p, n, "Chat opened from Phony") } else toast(c, "WhatsApp is not installed")
        return ok
    }

    /** Opens WhatsApp, the messages app or the email app itself, with nobody picked. */
    fun openApp(c: Context, a: Act) {
        val pkgs = when (a.base) { Act.WhatsApp -> listOf(Repo.WA, Repo.WAB); Act.Message -> listOfNotNull(Telephony.Sms.getDefaultSmsPackage(c)); Act.Telegram -> listOf(TELEGRAM); Act.Signal -> listOf(SIGNAL); else -> emptyList() }
        val tries = pkgs.mapNotNull { c.packageManager.getLaunchIntentForPackage(it) } +
            when (a) { Act.Message -> listOf(Intent.CATEGORY_APP_MESSAGING); Act.Email -> listOf(Intent.CATEGORY_APP_EMAIL); Act.Maps -> listOf(Intent.CATEGORY_APP_MAPS); Act.Calendar -> listOf(Intent.CATEGORY_APP_CALENDAR); else -> emptyList() }.map { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, it) }
        if (tries.none { start(c, it) }) toast(c, when (a.base) { Act.WhatsApp -> "WhatsApp is not installed"; Act.Email -> "No email app found"; Act.Message -> "No messages app found"; Act.Maps -> "No maps app found"; Act.Calendar -> "No calendar app found"; else -> "${a.label} is not installed" })
    }

    fun open(c: Context, i: Intent, otherwise: String) { if (!start(c, i)) toast(c, otherwise) }
    private fun start(c: Context, i: Intent) = try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }
    fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()

    // The SIM that a person's calls should use, when the user asked to remember it.
    fun simFor(key: String): String? = Repo.prefs.getString("sim:$key", null)
    fun rememberSim(key: String, h: PhoneAccountHandle) = Repo.prefs.edit().putString("sim:$key", h.id).apply()
}
