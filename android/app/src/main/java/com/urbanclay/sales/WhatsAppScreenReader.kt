package com.urbanclay.sales

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Reads the WhatsApp chat that is open on screen (Android accessibility, no WhatsApp API).
 * Fills the two gaps of notification capture:
 *   1. the salesperson's own replies (saved as kind "wa_reply", direction "out")
 *   2. client messages read with the chat already open (no notification is shown then)
 * Same privacy rules as notifications: only clients and unsaved numbers; "Not a client" is never saved.
 * Group chats are skipped. Nothing is typed, clicked or sent: the service only reads.
 */
class WhatsAppScreenReader : AccessibilityService() {
    private val io = Executors.newSingleThreadExecutor()
    private var lastScan = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName?.toString() !in WhatsAppListener.WHATSAPP_PACKAGES) return
        val now = System.currentTimeMillis()
        if (now - lastScan < 700) return          // WhatsApp fires many events; one read per 0.7 s is enough
        lastScan = now
        val root = rootInActiveWindow ?: return
        try { scan(root) } catch (e: Exception) { /* a screen we do not understand: ignore */ }
    }

    override fun onInterrupt() {}

    private fun scan(root: AccessibilityNodeInfo) {
        val api = Api(this)
        val uid = api.userId ?: return
        val chat = WaScreen.chatTitle(root) ?: return                 // not inside a 1:1 chat
        if (WaScreen.isGroup(root)) return
        val decision = Privacy.whatsAppDecision(this, chat)
        if (decision !is Privacy.Decision.Save) return

        val width = resources.displayMetrics.widthPixels
        for (m in WaScreen.messages(root, width)) {
            val key = Seen.chatKey(chat, m.outgoing, m.text, m.time)
            if (!Seen.firstTime(this, key)) continue
            val row = JSONObject()
                .put("salesperson_id", uid)
                .put("kind", if (m.outgoing) "wa_reply" else "wa_message")
                .put("direction", if (m.outgoing) "out" else "in")
                .put("phone", decision.phone ?: JSONObject.NULL)
                .put("contact_name", decision.contactName ?: JSONObject.NULL)
                .put("body", m.text)
                .put("occurred_at", m.time.atZone(ZoneId.systemDefault()).toInstant().toString())
                .put("status", if (m.outgoing) "done" else "new")
            io.execute {
                try { api.insert("interactions", row) } catch (e: Exception) { Outbox.add(this, row) }
            }
        }
        getSharedPreferences("sync", Context.MODE_PRIVATE).edit()
            .putLong("screen_last_read", System.currentTimeMillis()).apply()
    }
}

/** Reading WhatsApp's chat screen. Tolerant: works with WhatsApp and WhatsApp Business. */
object WaScreen {
    data class Msg(val text: String, val outgoing: Boolean, val time: LocalDateTime)

    private fun id(n: AccessibilityNodeInfo): String = n.viewIdResourceName?.substringAfter(":id/") ?: ""

    private fun walk(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (n == null || depth > 40) return
        out.add(n)
        for (i in 0 until n.childCount) walk(n.getChild(i), out, depth + 1)
    }

    private fun all(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = mutableListOf<AccessibilityNodeInfo>().also { walk(root, it) }

    /** Name or number shown at the top of an open chat; null on any other WhatsApp screen. */
    fun chatTitle(root: AccessibilityNodeInfo): String? {
        val nodes = all(root)
        if (nodes.none { id(it) == "entry" || id(it) == "conversation_entry_layout" || id(it) == "send" }) return null
        return nodes.firstOrNull { id(it) == "conversation_contact_name" }?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** Group chats show the sender's name above each message. */
    fun isGroup(root: AccessibilityNodeInfo): Boolean =
        all(root).any { id(it) == "name_in_group" || id(it) == "name_in_group_tv" }

    private val timeFormats = listOf("h:mm a", "hh:mm a", "H:mm", "HH:mm").map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }
    private val dateFormats = listOf("d MMMM yyyy", "MMMM d, yyyy", "d/M/yyyy", "dd/MM/yyyy", "d MMM yyyy").map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

    private fun parseTime(t: String): LocalTime? {
        val s = t.trim().uppercase(Locale.ENGLISH).replace(".", "").replace(" ", " ")
        for (f in timeFormats) try { return LocalTime.parse(s, f) } catch (_: Exception) {}
        return null
    }

    private fun parseDay(t: String): LocalDate? {
        val s = t.trim()
        val today = LocalDate.now()
        if (s.equals("today", true)) return today
        if (s.equals("yesterday", true)) return today.minusDays(1)
        for (f in dateFormats) try { return LocalDate.parse(s, f) } catch (_: Exception) {}
        for (d in 2..6L) {                                            // "Monday", "Tuesday"... within the last week
            val day = today.minusDays(d)
            if (s.equals(day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH), true)) return day
        }
        return null
    }

    /** Text messages visible on screen, oldest first, with direction and time. */
    fun messages(root: AccessibilityNodeInfo, screenWidth: Int): List<Msg> {
        val out = mutableListOf<Msg>()
        var day: LocalDate? = null
        val now = LocalDateTime.now()
        val nodes = all(root)
        for (n in nodes) {
            val nid = id(n)
            if (nid == "conversation_row_date_divider" || nid == "date_divider") {
                parseDay(n.text?.toString() ?: "")?.let { day = it }
                continue
            }
            if (nid != "message_text") continue
            val text = n.text?.toString()?.trim() ?: continue
            if (text.isEmpty()) continue
            // the row that holds this bubble: walk up until a node that also has the time ("date")
            var row: AccessibilityNodeInfo? = n.parent
            var timeText: String? = null
            var outgoing: Boolean? = null
            var hops = 0
            while (row != null && hops < 6 && timeText == null) {
                val inside = mutableListOf<AccessibilityNodeInfo>().also { walk(row, it) }
                timeText = inside.firstOrNull { id(it) == "date" }?.text?.toString()
                if (inside.any { id(it) == "status" }) outgoing = true     // tick marks only on our messages
                row = if (timeText == null) row.parent else row
                hops++
            }
            if (outgoing == null) {                                     // fallback: bubble on the right half = ours
                val r = Rect(); n.getBoundsInScreen(r)
                outgoing = r.centerX() > screenWidth * 0.55
            }
            val t = timeText?.let { parseTime(it) } ?: continue          // no time: probably not a message bubble
            var at = LocalDateTime.of(day ?: now.toLocalDate(), t)
            if (day == null && at.isAfter(now.plusMinutes(2))) at = at.minusDays(1)
            if (at.isBefore(now.minusDays(14))) continue                // old history: not imported from the screen
            out.add(Msg(text, outgoing == true, at))
        }
        return out
    }
}
