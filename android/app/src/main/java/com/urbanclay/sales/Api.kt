package com.urbanclay.sales

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : Exception(message)

/** Supabase over plain HTTP. All calls are blocking: run them off the main thread. */
class Api(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("session", Context.MODE_PRIVATE)
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val anon = BuildConfig.SUPABASE_ANON_KEY
    private val json = "application/json".toMediaType()

    val userId: String? get() = prefs.getString("uid", null)
    val email: String? get() = prefs.getString("email", null)
    val loggedIn: Boolean get() = prefs.getString("refresh", null) != null

    fun login(email: String, password: String) {
        val body = JSONObject().put("email", email.trim()).put("password", password).toString()
        val req = Request.Builder().url("$base/auth/v1/token?grant_type=password")
            .header("apikey", anon).post(body.toRequestBody(json)).build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw ApiException(r.code, "Login failed. Check email and password.")
            saveSession(JSONObject(text))
        }
    }

    fun logout() = prefs.edit().clear().apply()

    private fun saveSession(o: JSONObject) {
        prefs.edit()
            .putString("access", o.getString("access_token"))
            .putString("refresh", o.getString("refresh_token"))
            .putString("uid", o.getJSONObject("user").getString("id"))
            .putString("email", o.getJSONObject("user").optString("email"))
            .apply()
    }

    /** A valid access token for the live connection, refreshed if it expires within 10 minutes. */
    fun freshAccessToken(): String {
        val token = prefs.getString("access", null) ?: throw ApiException(401, "Not signed in")
        val exp = try {
            val part = token.split(".")[1]
            JSONObject(String(android.util.Base64.decode(part, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING))).optLong("exp")
        } catch (e: Exception) { 0L }
        if (exp - System.currentTimeMillis() / 1000 < 600 && !refresh()) throw ApiException(401, "Sign-in expired")
        return prefs.getString("access", null)!!
    }

    @Synchronized
    private fun refresh(): Boolean {
        val token = prefs.getString("refresh", null) ?: return false
        val body = JSONObject().put("refresh_token", token).toString()
        val req = Request.Builder().url("$base/auth/v1/token?grant_type=refresh_token")
            .header("apikey", anon).post(body.toRequestBody(json)).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return false
            saveSession(JSONObject(r.body?.string().orEmpty()))
            return true
        }
    }

    private fun send(build: () -> Request.Builder, retry: Boolean = true): String {
        val req = build()
            .header("apikey", anon)
            .header("Authorization", "Bearer ${prefs.getString("access", "")}")
            .build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 401 && retry && refresh()) return send(build, retry = false)
            if (!r.isSuccessful) throw ApiException(r.code, "Server error ${r.code}: ${text.take(200)}")
            return text
        }
    }

    /** GET /rest/v1/<pathAndQuery>, e.g. "clients?select=*&heat=eq.hot" */
    fun get(pathAndQuery: String): JSONArray {
        val text = send({ Request.Builder().url("$base/rest/v1/$pathAndQuery").get() })
        return if (text.isBlank()) JSONArray() else JSONArray(text)
    }

    fun insert(table: String, row: JSONObject): JSONObject? {
        val text = send({
            Request.Builder().url("$base/rest/v1/$table")
                .header("Prefer", "return=representation")
                .post(row.toString().toRequestBody(json))
        })
        val arr = if (text.isBlank()) JSONArray() else JSONArray(text)
        return if (arr.length() > 0) arr.getJSONObject(0) else null
    }

    fun update(table: String, filter: String, values: JSONObject) {
        send({
            Request.Builder().url("$base/rest/v1/$table?$filter")
                .patch(values.toString().toRequestBody(json))
        })
    }

    fun upload(path: String, bytes: ByteArray, contentType: String) {
        send({
            Request.Builder().url("$base/storage/v1/object/inbox/$path")
                .header("x-upsert", "true")
                .post(bytes.toRequestBody(contentType.toMediaType()))
        })
    }

    companion object {
        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .build()

        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}

fun JSONObject.str(key: String): String =
    if (has(key) && !isNull(key)) optString(key) else ""

fun JSONObject.obj(key: String): JSONObject =
    if (has(key) && !isNull(key)) optJSONObject(key) ?: JSONObject() else JSONObject()

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
