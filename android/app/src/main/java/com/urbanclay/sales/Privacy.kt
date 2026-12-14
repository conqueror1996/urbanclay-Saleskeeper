package com.urbanclay.sales

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import org.json.JSONArray

/**
 * Decides whose calls and WhatsApp messages the app may save.
 *
 * Saved:      existing clients, and numbers NOT saved in the phone (usually new enquiries).
 * Never saved: saved contacts who are not clients (family, friends), and anyone marked "Not a client".
 */
object Privacy {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("privacy", Context.MODE_PRIVATE)

    private fun set(ctx: Context, key: String): Set<String> {
        val arr = JSONArray(prefs(ctx).getString(key, "[]"))
        return (0 until arr.length()).map { arr.getString(it) }.toSet()
    }

    private fun save(ctx: Context, key: String, values: Collection<String>) {
        prefs(ctx).edit().putString(key, JSONArray(values.toList()).toString()).apply()
    }

    private fun key(name: String) = name.trim().lowercase()

    /** Business phone: every call and chat is saved, including saved contacts (except "Not a client"). */
    fun isBusinessPhone(ctx: Context): Boolean = prefs(ctx).getBoolean("business_phone", false)
    fun setBusinessPhone(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("business_phone", on).apply() }

    /** Downloads this salesperson's client list (phones and names) so the decision works offline. */
    fun refresh(ctx: Context, api: Api) {
        val uid = api.userId ?: return
        val rows = api.get("clients?select=phone,name,blocked&owner_id=eq.$uid").objects()
        val active = rows.filter { !it.optBoolean("blocked") }
        val blocked = rows.filter { it.optBoolean("blocked") }
        save(ctx, "client_phones", active.mapNotNull { Phone.normalize(it.str("phone")) })
        save(ctx, "client_names", active.map { key(it.str("name")) }.filter { it.isNotBlank() })
        save(ctx, "blocked", (set(ctx, "blocked") +
            blocked.mapNotNull { Phone.normalize(it.str("phone")) } +
            blocked.map { key(it.str("name")) }.filter { it.isNotBlank() }))
    }

    /** Called when the salesperson taps "Not a client". */
    fun block(ctx: Context, phone: String?, name: String?) {
        val add = listOfNotNull(Phone.normalize(phone), name?.let { key(it) }?.takeIf { it.isNotBlank() })
        save(ctx, "blocked", set(ctx, "blocked") + add)
        save(ctx, "client_phones", set(ctx, "client_phones") - add.toSet())
        save(ctx, "client_names", set(ctx, "client_names") - add.toSet())
    }

    /** Called when the salesperson adds a client by hand. */
    fun addClient(ctx: Context, phone: String?, name: String?) {
        Phone.normalize(phone)?.let { save(ctx, "client_phones", set(ctx, "client_phones") + it) }
        name?.let { key(it) }?.takeIf { it.isNotBlank() }?.let { save(ctx, "client_names", set(ctx, "client_names") + it) }
    }

    private fun isBlocked(ctx: Context, phone: String?, name: String?): Boolean {
        val b = set(ctx, "blocked")
        return (phone != null && phone in b) || (name != null && key(name) in b)
    }

    private fun isClient(ctx: Context, phone: String?, name: String?): Boolean =
        (phone != null && phone in set(ctx, "client_phones")) || (name != null && key(name) in set(ctx, "client_names"))

    /** WhatsApp shows a saved contact's name, or the number for unsaved senders. Returns the phone (may be null) or SKIP. */
    fun whatsAppDecision(ctx: Context, sender: String): Decision {
        val shownNumber = Phone.normalize(sender)
        if (shownNumber != null) {                                   // unsaved number: likely a new enquiry
            return if (isBlocked(ctx, shownNumber, null)) Decision.Skip else Decision.Save(shownNumber, null)
        }
        val phone = Phone.lookupByName(ctx, sender)                  // saved contact: only if a client
        if (isBlocked(ctx, phone, sender)) return Decision.Skip
        if (isBusinessPhone(ctx)) return Decision.Save(phone, sender)
        return if (isClient(ctx, phone, sender)) Decision.Save(phone, sender) else Decision.Skip
    }

    /** Same rule for phone calls. */
    fun shouldSaveCall(ctx: Context, rawNumber: String?): Boolean {
        val phone = Phone.normalize(rawNumber) ?: return false
        if (isBlocked(ctx, phone, null)) return false
        if (isClient(ctx, phone, null) || isBusinessPhone(ctx)) return true
        return !isSavedContact(ctx, phone)
    }

    private fun isSavedContact(ctx: Context, phone: String): Boolean {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return true   // cannot check: be safe and treat as personal
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phone))
        ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use {
            return it.count > 0
        }
        return false
    }

    sealed class Decision {
        data object Skip : Decision()
        data class Save(val phone: String?, val contactName: String?) : Decision()
    }
}
