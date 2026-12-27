package app.phony.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.DisconnectCause
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.PhoneNumberUtils
import android.util.Log
import app.phony.R
import app.phony.data.Actions
import app.phony.data.Person
import app.phony.data.Repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

data class Sim(val handle: PhoneAccountHandle, val label: String, val detail: String?)

/** A snapshot of one call for the screen. */
data class Line(
    val id: Int, val person: Person, val state: Int, val since: Long, val canHold: Boolean = true, val canMerge: Boolean = false, val canSwap: Boolean = false,
    val conference: Boolean = false, val members: Int = 0, val sims: List<Sim> = emptyList(), val label: String = "", val wait: String? = null, val ended: String? = null, val emergency: Boolean = false,
    /** Which SIM it uses, when there is more than one. */ val sim: String? = null,
    /** First names of the people in a conference. */ val with: List<String> = emptyList(),
) {
    val ringing get() = state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING
    val live get() = state == Call.STATE_ACTIVE
    val held get() = state == Call.STATE_HOLDING
}

val Line.title get() = if (!conference) person.name else if (with.size in 2..3) with.dropLast(1).joinToString(", ") + " and " + with.last() else "Conference"

data class Audio(val muted: Boolean = false, val route: Int = CallAudioState.ROUTE_EARPIECE, val routes: Int = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER)

/** The one place that knows about calls; the service fills it and the screen reads it. */
object Calls {
    val lines = MutableStateFlow<List<Line>>(emptyList())
    val audio = MutableStateFlow(Audio())
    internal var service: CallService? = null
    /** The call that just ended, until the strip after a call shows it. */
    internal var ended: Ended? = null
    internal var screenUp = false
    internal val calls = LinkedHashMap<Int, Call>()

    private fun with(id: Int, f: (Call) -> Unit) { calls[id]?.let { runCatching { f(it) }.onFailure { e -> Log.e("Phony", "call action", e) } } }
    fun answer(id: Int) = with(id) { it.answer(VideoProfile.STATE_AUDIO_ONLY) }
    fun decline(id: Int, text: String? = null) = with(id) { it.reject(text != null, text) }
    fun end(id: Int) = with(id) { it.disconnect() }
    fun hold(id: Int, on: Boolean) = with(id) { if (on) it.hold() else it.unhold() }
    fun swap(live: Int?, held: Int) { if (live != null && calls[live]?.details?.can(Call.Details.CAPABILITY_SWAP_CONFERENCE) == true) with(live) { it.swapConference() } else with(held) { it.unhold() } }
    fun merge(id: Int) = with(id) { c -> if (c.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) c.mergeConference() else c.conferenceableCalls.firstOrNull()?.let(c::conference) }
    fun tone(id: Int, k: Char) = with(id) { it.playDtmfTone(k) }
    fun toneEnd(id: Int) = with(id) { it.stopDtmfTone() }
    fun goOn(id: Int, yes: Boolean) = with(id) { it.postDialContinue(yes) }
    fun sim(id: Int, h: PhoneAccountHandle, keep: Boolean) = with(id) { c ->
        if (keep) c.details?.handle?.schemeSpecificPart?.let { Actions.rememberSim(Repo.key(it), h) }
        c.phoneAccountSelected(h, false)
    }
    fun mute(on: Boolean) { service?.setMuted(on) }
    @Suppress("DEPRECATION") fun route(r: Int) { service?.setAudioRoute(r) }
    fun speaker(on: Boolean) = route(if (on) CallAudioState.ROUTE_SPEAKER else if (audio.value.routes and CallAudioState.ROUTE_BLUETOOTH != 0) CallAudioState.ROUTE_BLUETOOTH else CallAudioState.ROUTE_WIRED_OR_EARPIECE)
}

class CallService : InCallService() {
    private val ids = HashMap<Call, Int>()
    private val waits = HashMap<Int, String?>()
    private val listeners = HashMap<Call, Call.Callback>()

    override fun onCreate() {
        super.onCreate()
        Calls.service = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(RING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        nm.createNotificationChannel(NotificationChannel(LIVE, "Current call", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) })
        nm.deleteNotificationChannel("live") // 0.4 kept this one among the silent notifications.
        // A call can start the app before contacts are read; fill in the name once they are.
        names = Repo.scope.launch(Dispatchers.Main) { Repo.contacts.collect { if (Calls.calls.isNotEmpty()) publish() } }
    }
    private var names: Job? = null
    override fun onDestroy() {
        names?.cancel(); shownFor = null
        Calls.service = null; Calls.calls.clear(); Calls.lines.value = emptyList(); Calls.audio.value = Audio()
        getSystemService(NotificationManager::class.java).run { cancel(NOTE); cancel(NOTE_RING) }
        super.onDestroy()
    }

    override fun onCallAdded(c: Call) {
        val id = nextId++
        ids[c] = id; Calls.calls[id] = c
        val cb = object : Call.Callback() {
            override fun onStateChanged(c: Call, s: Int) = publish()
            override fun onDetailsChanged(c: Call, d: Call.Details) = publish()
            override fun onConferenceableCallsChanged(c: Call, l: MutableList<Call>) = publish()
            override fun onParentChanged(c: Call, p: Call?) = publish()
            override fun onChildrenChanged(c: Call, l: MutableList<Call>) = publish()
            override fun onPostDialWait(c: Call, rest: String) { waits[id] = rest; publish() }
        }
        listeners[c] = cb; c.registerCallback(cb)
        // The person may have asked to always use one SIM here.
        if (c.now == Call.STATE_SELECT_PHONE_ACCOUNT) {
            val kept = c.details?.handle?.schemeSpecificPart?.let { Actions.simFor(Repo.key(it)) }
            sims(c).firstOrNull { it.handle.id == kept }?.let { c.phoneAccountSelected(it.handle, false) }
        }
        publish()
        // Started by this call: look up just this caller, since reading everyone takes longer.
        c.details?.handle?.takeIf { it.scheme == "tel" }?.schemeSpecificPart?.let { n -> Repo.scope.launch(Dispatchers.IO) { if (runCatching { Repo.meet(n) }.getOrDefault(false)) launch(Dispatchers.Main) { if (Calls.calls.isNotEmpty()) publish() } } }
        val ringing = c.now == Call.STATE_RINGING
        val nm = getSystemService(NotificationManager::class.java)
        // An incoming call is shown by its notification. Without that right, open the screen directly.
        if (!ringing || !nm.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent())) runCatching { startActivity(screen()) }.onFailure { Log.e("Phony", "call screen", it) }
    }

    override fun onCallRemoved(c: Call) {
        listeners.remove(c)?.let(c::unregisterCallback)
        ids.remove(c)?.let { Calls.calls.remove(it); waits.remove(it) }
        if (Calls.calls.isEmpty()) Calls.ended = after(c)
        // Reasons such as airplane mode, which Android leaves to the phone app to show.
        c.details?.disconnectCause?.let { why -> if (why.code == DisconnectCause.ERROR || why.code == DisconnectCause.RESTRICTED || why.code == DisconnectCause.BUSY) (why.description?.toString()?.takeIf { it.isNotBlank() } ?: if (why.code == DisconnectCause.BUSY) "The line is busy" else null)?.let { Actions.toast(this, it) } }
        publish()
        // The call screen shows the strip itself, once "Call ended" could be read.
        if (Calls.calls.isEmpty() && !Calls.screenUp) Calls.ended?.let { Calls.ended = null; AfterActivity.open(this, it) }
        Repo.refresh(1200)
    }

    /** Calls that were answered or placed from here. Missed ones get a notification instead. */
    private fun after(c: Call): Ended? {
        val d = c.details ?: return null
        val n = d.handle?.takeIf { it.scheme == "tel" && d.handlePresentation == TelecomManager.PRESENTATION_ALLOWED }?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return null
        if (d.connectTimeMillis <= 0 && d.callDirection != Call.Details.DIRECTION_OUTGOING) return null
        if (runCatching { getSystemService(android.telephony.TelephonyManager::class.java).isEmergencyNumber(n) }.getOrDefault(false)) return null
        return Ended(n, if (d.connectTimeMillis > 0) (System.currentTimeMillis() - d.connectTimeMillis) / 1000 else 0)
    }

    @Deprecated("Replaced in Android 14, and still sent there")
    override fun onCallAudioStateChanged(a: CallAudioState) { Calls.audio.value = Audio(a.isMuted, a.route, a.supportedRouteMask); note(Calls.lines.value) }
    override fun onBringToForeground(showDialpad: Boolean) { startActivity(screen()) }
    override fun onSilenceRinger() = Unit

    private fun screen() = Intent(this, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)

    private fun sims(c: Call): List<Sim> {
        val tm = getSystemService(TelecomManager::class.java)
        val handles = if (Build.VERSION.SDK_INT >= 31) c.details?.let { d -> (@Suppress("DEPRECATION") d.intentExtras?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS)) } else null
        val all = handles?.takeIf { it.isNotEmpty() } ?: runCatching { tm.callCapablePhoneAccounts }.getOrDefault(emptyList())
        return all.map { h -> val a = runCatching { tm.getPhoneAccount(h) }.getOrNull(); Sim(h, a?.label?.toString() ?: "SIM", a?.address?.schemeSpecificPart?.takeIf { it.isNotBlank() }) }
    }

    private val simNames = HashMap<PhoneAccountHandle, String?>()
    private fun simName(h: PhoneAccountHandle): String? = simNames.getOrPut(h) {
        val tm = getSystemService(TelecomManager::class.java)
        if ((runCatching { tm.callCapablePhoneAccounts }.getOrNull()?.size ?: 0) < 2) null else runCatching { tm.getPhoneAccount(h)?.label?.toString() }.getOrNull()
    }

    private fun publish() {
        val list = Calls.calls.filterValues { it.parent == null }.map { (id, c) ->
            val d = c.details
            val conf = d.hasProperty(Call.Details.PROPERTY_CONFERENCE)
            val number = d.handle?.takeIf { it.scheme == "tel" && d.handlePresentation == TelecomManager.PRESENTATION_ALLOWED }?.schemeSpecificPart
            val s = c.now
            Line(
                id, Person(Repo.byNumber(number), number), s, d.connectTimeMillis, d.can(Call.Details.CAPABILITY_HOLD) || s == Call.STATE_HOLDING,
                d.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) || c.conferenceableCalls.isNotEmpty(), d.can(Call.Details.CAPABILITY_SWAP_CONFERENCE), conf, c.children.size,
                if (s == Call.STATE_SELECT_PHONE_ACCOUNT) sims(c) else emptyList(),
                Repo.byNumber(number)?.numbers?.firstOrNull { it.key == Repo.key(number!!) }?.label?.lowercase() ?: "",
                waits[id], if (s == Call.STATE_DISCONNECTED) d.disconnectCause?.label?.toString()?.takeIf { it.isNotBlank() } ?: "Call ended" else null,
                number != null && runCatching { getSystemService(android.telephony.TelephonyManager::class.java).isEmergencyNumber(number) }.getOrDefault(PhoneNumberUtils.isEmergencyNumber(number)),
                d.accountHandle?.let(::simName),
                if (conf) c.children.map { x -> x.details?.handle?.takeIf { it.scheme == "tel" }?.schemeSpecificPart.let { Person(Repo.byNumber(it), it).first } } else emptyList(),
            )
        }
        Calls.lines.value = list
        note(list)
    }
    internal fun waitDone(id: Int) { waits.remove(id); publish() }

    private var shownFor: List<Any>? = null
    private fun note(list: List<Line>) {
        val nm = getSystemService(NotificationManager::class.java)
        val l = list.firstOrNull { it.ringing } ?: list.firstOrNull { it.live } ?: list.firstOrNull { it.state != Call.STATE_DISCONNECTED }
        if (l == null) { nm.cancel(NOTE); nm.cancel(NOTE_RING); shownFor = null; return }
        val audio = Calls.audio.value; val loud = audio.route == CallAudioState.ROUTE_SPEAKER
        val k = listOf(l.id, l.state, l.title, audio.muted, loud)
        if (k == shownFor) return
        shownFor = k
        // Two notes, so the banner of a ringing call goes away once it is answered.
        val at = if (l.ringing) NOTE_RING else NOTE; nm.cancel(if (l.ringing) NOTE else NOTE_RING)
        fun post(photo: Bitmap?) = runCatching { nm.notify(at, build(l, photo)) }.recoverCatching { nm.notify(at, build(l, photo, plain = true)) }.onFailure { Log.e("Phony", "notification", it) }
        post(null)
        val uri = l.person.contact?.photo ?: return
        Repo.scope.launch(Dispatchers.IO) {
            val b = runCatching { contentResolver.openInputStream(Uri.parse(uri))?.use(BitmapFactory::decodeStream) }.getOrNull() ?: return@launch
            // On the main thread, so it can never land after the call was taken down.
            launch(Dispatchers.Main) { if (shownFor == k) post(b) }
        }
    }

    private fun build(l: Line, photo: Bitmap?, plain: Boolean = false): Notification {
        val open = PendingIntent.getActivity(this, 0, screen(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun act(what: String, code: Int) = PendingIntent.getBroadcast(this, code + l.id * 4, Intent(this, CallActionReceiver::class.java).setAction(what).putExtra("id", l.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val answer = PendingIntent.getActivity(this, 1 + l.id * 4, screen().setAction(ANSWER).putExtra("id", l.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(this, if (l.ringing) RING else LIVE).setSmallIcon(R.drawable.ic_call).setContentTitle(l.title).setContentIntent(open)
            .setOngoing(true).setCategory(Notification.CATEGORY_CALL).setVisibility(Notification.VISIBILITY_PUBLIC).setColor(0xFF1C2758.toInt()).setOnlyAlertOnce(true)
        photo?.let { b.setLargeIcon(it) }
        // Not while it is still calling: a call that ends right away could leave Android's call chip in the status bar.
        val who = if (Build.VERSION.SDK_INT >= 31 && !plain && (l.ringing || l.live || l.held)) android.app.Person.Builder().setName(l.title).setImportant(true).apply { photo?.let { setIcon(Icon.createWithBitmap(it)) } }.build() else null
        if (l.ringing) {
            b.setFullScreenIntent(open, true).setContentText("Incoming call")
            if (Build.VERSION.SDK_INT >= 31 && who != null) {
                b.setStyle(Notification.CallStyle.forIncomingCall(who, act(DECLINE, 2), answer))
            } else b.addAction(Notification.Action.Builder(null, "Decline", act(DECLINE, 2)).build()).addAction(Notification.Action.Builder(null, "Answer", answer).build())
        } else {
            b.setContentText(if (l.held) "On hold" else if (l.live) "On a call" else "Calling")
            val audio = Calls.audio.value; val loud = audio.route == CallAudioState.ROUTE_SPEAKER
            b.addAction(Notification.Action.Builder(null, if (audio.muted) "Unmute" else "Mute", act(if (audio.muted) UNMUTE else MUTE, 3)).build())
                .addAction(Notification.Action.Builder(null, if (loud) "Speaker off" else "Speaker", act(if (loud) QUIET else LOUD, 3)).build())
            // Android asks for a full screen intent with this style. At this channel's importance it never opens by itself.
            if (Build.VERSION.SDK_INT >= 31 && who != null) b.setStyle(Notification.CallStyle.forOngoingCall(who, act(END, 3))).setFullScreenIntent(open, false)
            else b.addAction(Notification.Action.Builder(null, "End call", act(END, 3)).build())
            if (l.live && l.since > 0) b.setWhen(l.since).setUsesChronometer(true).setShowWhen(true)
            else b.setWhen(0).setShowWhen(false) // No timer in the status bar before someone answers.
        }
        return b.build()
    }

    companion object {
        private var nextId = 1
        const val NOTE = 7; const val NOTE_RING = 6; const val RING = "ring"; const val LIVE = "call"
        const val ANSWER = "app.phony.ANSWER"; const val DECLINE = "app.phony.DECLINE"; const val END = "app.phony.END"
        const val MUTE = "app.phony.MUTE"; const val UNMUTE = "app.phony.UNMUTE"; const val LOUD = "app.phony.LOUD"; const val QUIET = "app.phony.QUIET"
        @Suppress("DEPRECATION") private val Call.now get() = if (Build.VERSION.SDK_INT >= 31) details.state else state
    }
}

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra("id", -1)
        when (i.action) { CallService.DECLINE -> Calls.decline(id); CallService.END -> Calls.end(id); CallService.MUTE -> Calls.mute(true); CallService.UNMUTE -> Calls.mute(false); CallService.LOUD -> Calls.speaker(true); CallService.QUIET -> Calls.speaker(false) }
    }
}
