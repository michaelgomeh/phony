package app.phony.data

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Saves WhatsApp messages as their notifications arrive. WhatsApp offers no other way in.
 * Google and Samsung Messages are read too, because RCS chats never reach Android's text store.
 */
class ChatListener : NotificationListenerService() {
    override fun onListenerConnected() { runCatching { activeNotifications?.forEach(::save) }.onFailure { Log.e("Phony", "active", it) } }
    override fun onNotificationPosted(n: StatusBarNotification) = save(n)

    private fun save(s: StatusBarNotification) {
        val app = when (s.packageName) { Repo.WA, Repo.WAB -> "wa"; History.RCS_GOOGLE, History.RCS_SAMSUNG -> "sms"; else -> return }
        val rows = runCatching { read(app, s.notification, s.postTime) }.onFailure { Log.e("Phony", "notification", it) }.getOrDefault(emptyList())
        if (rows.isEmpty()) return
        Repo.scope.launch(Dispatchers.IO) { if (Repo.db.addChats(rows) > 0) Repo.heard() }
    }

    companion object {
        fun read(app: String, n: Notification, posted: Long): List<ChatRow> {
            val x = n.extras ?: return emptyList()
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || x.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return emptyList()
            val title = (x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: x.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.clean() ?: return emptyList()
            if (title.isEmpty()) return emptyList()
            val key = keyOf(n.shortcutId, title)
            if (n.category == Notification.CATEGORY_CALL || n.category == Notification.CATEGORY_MISSED_CALL) {
                // The ongoing call's notification is posted again every few seconds; its start time stays the same.
                val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.clean()?.takeIf { it.isNotEmpty() } ?: "WhatsApp call"
                val at = if (n.`when` > 0) n.`when` else posted / 60_000 * 60_000
                return if (app == "wa") listOf(ChatRow(app, title, key, text, false, at, History.CALL)) else emptyList()
            }
            @Suppress("DEPRECATION")
            val msgs = Notification.MessagingStyle.Message.getMessagesFromBundleArray(x.getParcelableArray(Notification.EXTRA_MESSAGES))
            return msgs.mapNotNull { m ->
                val text = m.text?.toString()?.clean()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                // No sender means the phone's owner, for example a reply typed in the notification.
                ChatRow(app, title, key, text, m.senderPerson == null, m.timestamp, History.LIVE)
            }
        }

        /** The number behind a chat: from WhatsApp's own id, from the title, or from the contact with that name. */
        private fun keyOf(shortcut: String?, title: String): String? {
            shortcut?.takeIf { it.endsWith("@s.whatsapp.net") }?.substringBefore('@')?.takeIf { d -> d.length in 7..15 && d.all { it.isDigit() } }?.let { return Repo.key("+$it") }
            if (title.count { it.isDigit() } >= 5 && title.none { it.isLetter() }) return Repo.key(title)
            // Only trust a name when exactly one contact has it.
            return Repo.contacts.value?.filter { it.name == title }?.singleOrNull()?.numbers?.singleOrNull()?.key
        }

        private fun String.clean() = filterNot { it in "\u200e\u200f\u202a\u202b\u202c\u2068\u2069" }.trim()
    }
}
