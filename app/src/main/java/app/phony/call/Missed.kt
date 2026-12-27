package app.phony.call

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CallLog.Calls as Log
import android.telecom.TelecomManager
import androidx.compose.ui.graphics.toArgb
import app.phony.MainActivity
import app.phony.R
import app.phony.data.Person
import app.phony.data.Repo
import app.phony.data.str
import app.phony.ui.Act
import app.phony.ui.C
import app.phony.ui.faceBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class MissedCall(val id: Long, val number: String, val key: String, val date: Long)

/** Phony's own missed call notifications: one for each caller, with ways to reach them back. */
object Missed {
    private const val CHANNEL = "missed"; private const val ID = 8; private const val SUMMARY = "missed"
    private val nm get() = Repo.app.getSystemService(NotificationManager::class.java)

    /** Calls missed before Phony took this over are old news. Called whenever the app starts. */
    fun init() { if (!Repo.prefs.contains("missedSince")) Repo.prefs.edit().putLong("missedSince", System.currentTimeMillis() - 3_600_000).apply() }

    private fun unseen(): List<MissedCall> {
        if (!Repo.canCalls) return emptyList()
        return Repo.app.contentResolver.query(Log.CONTENT_URI, arrayOf(Log._ID, Log.NUMBER, Log.DATE, Log.NUMBER_PRESENTATION),
            "${Log.TYPE}=${Log.MISSED_TYPE} AND ${Log.NEW}=1 AND ${Log.DATE}>?", arrayOf("${Repo.prefs.getLong("missedSince", 0)}"), "${Log.DATE} DESC")?.use { q ->
            buildList { while (q.moveToNext()) { val n = if (q.getInt(3) == Log.PRESENTATION_ALLOWED) q.str(1) else ""; add(MissedCall(q.getLong(0), n, if (n.isBlank()) "" else Repo.key(n), q.getLong(2))) } }
        }.orEmpty()
    }

    /** Shows what is still unseen. Returns how many callers that is. */
    fun show(): Int {
        val by = unseen().groupBy { it.key }
        nm.activeNotifications.filter { it.id == ID && it.tag != SUMMARY && it.tag.removePrefix("m:") !in by }.forEach { nm.cancel(it.tag, ID) }
        if (by.isEmpty()) { nm.cancel(SUMMARY, ID); return 0 }
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Missed calls", NotificationManager.IMPORTANCE_DEFAULT))
        if (Repo.contacts.value == null && Repo.canContacts) runCatching { Repo.contacts.value = Repo.loadContacts() }
        val told = Repo.prefs.getLong("missedTold", 0)
        by.forEach { (k, l) -> nm.notify("m:$k", ID, build(l, l[0].date > told)) }
        Repo.prefs.edit().putLong("missedTold", by.values.maxOf { it[0].date }).apply()
        // Always there, even for one caller: removing it would make Android drop the callers under it too.
        val n = by.values.sumOf { it.size }
        nm.notify(SUMMARY, ID, base().setContentTitle(if (n == 1) "Missed call" else "$n missed calls").setGroupSummary(true).setContentIntent(recents()).setDeleteIntent(seenIntent(null)).build())
        return by.size
    }

    private fun base() = Notification.Builder(Repo.app, CHANNEL).setSmallIcon(R.drawable.ic_missed).setColor(C.night.toArgb()).setGroup(CHANNEL)
        .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN).setCategory(Notification.CATEGORY_MISSED_CALL).setAutoCancel(true)
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private fun recents() = PendingIntent.getActivity(Repo.app, 90, Intent(Repo.app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setType(Log.CONTENT_TYPE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)
    private fun seenIntent(key: String?) = PendingIntent.getBroadcast(Repo.app, 0, Intent(Repo.app, SeenReceiver::class.java).setData(Uri.fromParts("missed", key ?: "*", null)).putExtra("key", key), FLAGS)

    private fun build(l: List<MissedCall>, alert: Boolean): Notification {
        val c = l[0]; val p = Person(Repo.byNumber(c.number), c.number.takeIf { it.isNotBlank() })
        val b = base().setContentTitle(p.name).setContentText(if (l.size == 1) "Missed call" else "${l.size} missed calls").setWhen(c.date).setShowWhen(true)
            .setOnlyAlertOnce(!alert).setLargeIcon(faceBitmap(p)).setContentIntent(recents()).setDeleteIntent(seenIntent(c.key))
        if (p.number != null) Act.MAIN.forEach { a ->
            val i = Intent(Repo.app, ReachActivity::class.java).setData(Uri.fromParts(a.name, c.key, null)).putExtra("act", a.name).putExtra("number", c.number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            b.addAction(Notification.Action.Builder(null, if (a == Act.Phone) "Call back" else a.button, PendingIntent.getActivity(Repo.app, 0, i, FLAGS)).build())
        }
        return b.build()
    }

    /** Marks calls from [key] as seen, or all of them. */
    fun seen(key: String?) {
        val all = unseen(); val mine = all.filter { key == null || it.key == key }
        if (mine.isNotEmpty() && Repo.can(Manifest.permission.WRITE_CALL_LOG)) Repo.app.contentResolver.update(Log.CONTENT_URI, ContentValues().apply { put(Log.NEW, 0); put(Log.IS_READ, 1) },
            "${Log._ID} IN (${mine.joinToString(",") { "${it.id}" }})", null)
        if (mine.size == all.size) {
            // Android counts missed calls too, and clears them all at once.
            if (all.isNotEmpty() && Repo.isPhoneApp) runCatching { Repo.app.getSystemService(TelecomManager::class.java).cancelMissedCallsNotification() }
            nm.activeNotifications.filter { it.id == ID }.forEach { nm.cancel(it.tag, ID) }
        } else show()
    }
}

/** Android sends this to the phone app instead of showing its own missed call notification. */
class MissedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION) return
        val count = i.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, 1); val done = goAsync()
        Repo.scope.launch(Dispatchers.IO) {
            try {
                // The call can reach the log a moment after this message. Reading twice also catches a second caller.
                if (count == 0) Missed.show() else { delay(400); if (Missed.show() == 0) { delay(1500); Missed.show() } }
            } catch (e: Exception) { android.util.Log.e("Phony", "missed", e) } finally { done.finish() }
        }
    }
}

class SeenReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val done = goAsync()
        Repo.scope.launch(Dispatchers.IO) { try { Missed.seen(i.getStringExtra("key")) } catch (e: Exception) { android.util.Log.e("Phony", "seen", e) } finally { done.finish() } }
    }
}
