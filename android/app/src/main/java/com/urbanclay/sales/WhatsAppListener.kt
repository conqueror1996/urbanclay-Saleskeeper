package com.urbanclay.sales

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.Executors

/**
 * Saves every new WhatsApp message from a client to their file.
 * Uses Android's notification access (no WhatsApp API). Group chats are skipped.
 */
class WhatsAppListener : NotificationListenerService() {
    private val io = Executors.newSingleThreadExecutor()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in WHATSAPP_PACKAGES) return
        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val api = Api(this)
        val uid = api.userId ?: return

        val messages = mutableListOf<Triple<String, String, Long>>()   // sender, text, time
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        if (style != null) {
            if (style.isGroupConversation) return
            for (m in style.messages) {
                val sender = m.person?.name?.toString() ?: style.conversationTitle?.toString() ?: continue
                val text = m.text?.toString() ?: continue
                messages.add(Triple(sender, text, m.timestamp))
            }
        } else {
            val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
            val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
            messages.add(Triple(title, text, sbn.postTime))
        }

        for ((sender, text, time) in messages) {
            if (isSystemText(sender, text)) continue
            // Privacy: only clients and unsaved numbers. Family and friends are never saved.
            val decision = Privacy.whatsAppDecision(this, sender)
            if (decision !is Privacy.Decision.Save) continue
            val key = "${sender}|${time}|${text.hashCode()}"
            if (!Seen.firstTime(this, key)) continue
            // shared key with the screen reader, so a message seen both ways is saved once
            val at = java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(if (time > 0) time else sbn.postTime), java.time.ZoneId.systemDefault())
            if (!Seen.firstTime(this, Seen.chatKey(sender, false, text, at))) continue
            val row = JSONObject()
                .put("salesperson_id", uid)
                .put("kind", "wa_message")
                .put("direction", "in")
                .put("phone", decision.phone ?: JSONObject.NULL)
                .put("contact_name", decision.contactName ?: JSONObject.NULL)
                .put("body", text)
                .put("occurred_at", Instant.ofEpochMilli(if (time > 0) time else sbn.postTime).toString())
                .put("status", "new")
            io.execute {
                try { api.insert("interactions", row) } catch (e: Exception) { Outbox.add(this, row) }
            }
        }
    }

    private fun isSystemText(sender: String, text: String): Boolean {
        val t = text.lowercase()
        return sender.equals("WhatsApp", ignoreCase = true) ||
            t.contains("new messages") || t.contains("checking for new messages") ||
            t.startsWith("missed voice call") || t.startsWith("missed video call") ||
            t.startsWith("incoming voice call") || t.startsWith("ringing")
    }

    companion object {
        val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
}

/** Remembers recent messages so the same notification is not saved twice. */
object Seen {
    /** Same message, whether it came from a notification or from the screen. */
    fun chatKey(chat: String, outgoing: Boolean, text: String, at: java.time.LocalDateTime): String {
        val who = chat.filter { it.isDigit() }.takeLast(10).ifEmpty { chat.trim().lowercase() }
        val minute = at.withSecond(0).withNano(0)
        return "c|$who|${if (outgoing) "out" else "in"}|$minute|${text.trim().hashCode()}"
    }

    @Synchronized
    fun firstTime(ctx: Context, key: String): Boolean {
        val prefs = ctx.getSharedPreferences("seen", Context.MODE_PRIVATE)
        val arr = JSONArray(prefs.getString("keys", "[]"))
        for (i in 0 until arr.length()) if (arr.getString(i) == key) return false
        arr.put(key)
        val trimmed = JSONArray()
        val start = maxOf(0, arr.length() - 3000)
        for (i in start until arr.length()) trimmed.put(arr.getString(i))
        prefs.edit().putString("keys", trimmed.toString()).apply()
        return true
    }
}
