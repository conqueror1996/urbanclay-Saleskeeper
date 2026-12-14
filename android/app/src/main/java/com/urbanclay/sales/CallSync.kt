package com.urbanclay.sales

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CallLog
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID
import kotlin.math.abs

/** Finds each new phone call in the call log, matches the phone's own recording, and uploads it. */
object CallSync {
    private const val MIN_CALL_SECONDS = 15
    private const val WAIT_FOR_RECORDING_MS = 15 * 60 * 1000L

    private data class Rec(val id: Long, val name: String, val path: String, val addedSec: Long, val durationMs: Long)

    fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun granted(ctx: Context, p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun setBaselineIfNeeded(ctx: Context) {
        val prefs = ctx.getSharedPreferences("sync", Context.MODE_PRIVATE)
        if (prefs.getLong("last_call_ms", 0L) == 0L) {
            // Start from 2 hours before first login so old call history is not uploaded.
            prefs.edit().putLong("last_call_ms", System.currentTimeMillis() - 2 * 3600 * 1000L).apply()
        }
    }

    /** Returns the number of calls uploaded. One run at a time, so a call is never uploaded twice. */
    @Synchronized
    fun run(ctx: Context, api: Api): Int {
        val uid = api.userId ?: return 0
        if (!granted(ctx, Manifest.permission.READ_CALL_LOG) || !granted(ctx, audioPermission())) return 0
        setBaselineIfNeeded(ctx)
        val prefs = ctx.getSharedPreferences("sync", Context.MODE_PRIVATE)
        var cursor = prefs.getLong("last_call_ms", 0L)
        var uploaded = 0

        val projection = arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION,
            CallLog.Calls.TYPE, CallLog.Calls.CACHED_NAME)
        val calls = mutableListOf<List<Any?>>()
        ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, projection,
            "${CallLog.Calls.DATE} > ?", arrayOf(cursor.toString()), "${CallLog.Calls.DATE} ASC")?.use { c ->
            while (c.moveToNext()) {
                calls.add(listOf(c.getString(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getString(4)))
            }
        }

        for (call in calls) {
            val number = call[0] as String?
            val start = call[1] as Long
            val durSec = call[2] as Long
            val type = call[3] as Int
            val name = call[4] as String?
            val end = start + durSec * 1000
            val who = name ?: number ?: "unknown"
            if (durSec < MIN_CALL_SECONDS) { note(ctx, start, "$who: skipped, shorter than $MIN_CALL_SECONDS seconds"); cursor = start; continue }
            // Privacy: personal calls (saved contacts who aren't clients, or "Not a client") are never uploaded
            if (!Privacy.shouldSaveCall(ctx, number)) {
                note(ctx, start, "$who: skipped, personal contact (turn on \"Business phone\" in Setup to record all calls)")
                cursor = start; continue
            }

            val rec = findRecording(ctx, start, end, durSec, Phone.normalize(number))
            if (rec == null) {
                if (System.currentTimeMillis() - end < WAIT_FOR_RECORDING_MS) break   // recorder may still be saving
                note(ctx, start, "$who: no call recording found. Is auto-record on in the Phone app?")
                cursor = start; continue                                              // no recording for this call
            }
            val ext = rec.name.substringAfterLast('.', "m4a").lowercase()
            val path = "$uid/${UUID.randomUUID()}.$ext"
            val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, rec.id)
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: run { cursor = start; null }
            if (bytes != null) {
                api.upload(path, bytes, mimeFor(ext))
                api.insert("interactions", JSONObject()
                    .put("salesperson_id", uid)
                    .put("kind", "call")
                    .put("direction", if (type == CallLog.Calls.OUTGOING_TYPE) "out" else "in")
                    .put("phone", Phone.normalize(number) ?: JSONObject.NULL)
                    .put("contact_name", name ?: JSONObject.NULL)
                    .put("audio_path", path)
                    .put("duration_sec", durSec)
                    .put("occurred_at", Instant.ofEpochMilli(start).toString())
                    .put("status", "uploaded"))
                uploaded++
                note(ctx, start, "$who: uploaded, call note coming in about a minute")
            }
            cursor = start
            prefs.edit().putLong("last_call_ms", cursor).apply()
        }
        prefs.edit().putLong("last_call_ms", cursor).apply()
        return uploaded
    }

    /** What happened to the most recent call, shown on the Setup screen. */
    private fun note(ctx: Context, start: Long, text: String) {
        val p = ctx.getSharedPreferences("sync", Context.MODE_PRIVATE)
        if (start >= p.getLong("last_note_ms", 0L)) p.edit().putLong("last_note_ms", start).putString("last_note", text).apply()
    }

    fun lastCallNote(ctx: Context): String? {
        val p = ctx.getSharedPreferences("sync", Context.MODE_PRIVATE)
        val text = p.getString("last_note", null) ?: return null
        val t = java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(p.getLong("last_note_ms", 0L)))
        return "$t · $text"
    }

    private fun findRecording(ctx: Context, start: Long, end: Long, durSec: Long, phone: String?): Rec? {
        val pathCol = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.RELATIVE_PATH else MediaStore.Audio.Media.DATA
        val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, pathCol,
            MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DURATION)
        val from = start / 1000 - 30
        val to = end / 1000 + 600
        val found = mutableListOf<Rec>()
        ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection,
            "${MediaStore.Audio.Media.DATE_ADDED} BETWEEN ? AND ?", arrayOf(from.toString(), to.toString()), null)?.use { c ->
            while (c.moveToNext()) {
                found.add(Rec(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getLong(3), c.getLong(4)))
            }
        }
        val last4 = phone?.takeLast(4)
        return found
            .filter { r ->
                val text = (r.path + "/" + r.name).lowercase()
                text.contains("call") || (last4 != null && r.name.filter { it.isDigit() }.contains(last4))
            }
            .filter { r -> r.durationMs <= 0 || abs(r.durationMs / 1000 - durSec) <= maxOf(20, durSec / 3) }
            .minByOrNull { r -> abs(r.addedSec - end / 1000) }
    }

    fun mimeFor(ext: String): String = when (ext) {
        "m4a", "mp4", "3gp" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "amr" -> "audio/amr"
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        "aac" -> "audio/aac"
        else -> "application/octet-stream"
    }
}

/** WhatsApp messages wait here if the phone is offline, then upload on the next sync. */
object Outbox {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("outbox", Context.MODE_PRIVATE)

    @Synchronized
    fun add(ctx: Context, row: JSONObject) {
        val arr = JSONArray(prefs(ctx).getString("rows", "[]"))
        arr.put(row)
        prefs(ctx).edit().putString("rows", arr.toString()).apply()
    }

    @Synchronized
    fun flush(ctx: Context, api: Api): Int {
        val arr = JSONArray(prefs(ctx).getString("rows", "[]"))
        val left = JSONArray()
        var sent = 0
        for (row in arr.objects()) {
            try { api.insert("interactions", row); sent++ } catch (e: Exception) { left.put(row) }
        }
        prefs(ctx).edit().putString("rows", left.toString()).apply()
        return sent
    }
}
