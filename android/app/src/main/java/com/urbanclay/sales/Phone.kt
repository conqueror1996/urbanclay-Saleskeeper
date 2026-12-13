package com.urbanclay.sales

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

object Phone {
    /** Keep the last 10 digits of an Indian number. Returns null when there are too few digits. */
    fun normalize(raw: String?): String? {
        val digits = raw.orEmpty().filter { it.isDigit() }
        return if (digits.length >= 10) digits.takeLast(10) else null
    }

    /** Find a saved contact's number by their display name (WhatsApp notifications show names, not numbers). */
    fun lookupByName(context: Context, name: String): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER)
        context.contentResolver.query(
            uri, projection, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?", arrayOf(name), null
        )?.use { c ->
            if (c.moveToFirst()) return normalize(c.getString(0))
        }
        return null
    }
}
