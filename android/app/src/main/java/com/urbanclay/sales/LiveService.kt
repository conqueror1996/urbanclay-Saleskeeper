package com.urbanclay.sales

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Keeps UrbanClay Sales live in the background (shown as a quiet notification):
 *  - notices the moment a phone call ends and uploads its recording within about a minute
 *  - holds a live connection to the database so new alerts and call cards appear instantly
 */
class LiveService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var socket: WebSocket? = null
    private var ref = 1
    private var retryDelayMs = 2_000L
    private var stopped = false
    private var wasInCall = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("UrbanClay Sales is active")
            .setContentText("Saving client calls and watching for messages")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE))
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
        watchCalls()
        connect()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (unregister == null) watchCalls()          // permission may have been granted since
        if (socket == null) connect()
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        socket?.close(1000, "stopped")
        unwatchCalls()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ calls
    private fun onCallState(state: Int) {
        if (state == TelephonyManager.CALL_STATE_OFFHOOK) wasInCall = true
        if (state == TelephonyManager.CALL_STATE_IDLE && wasInCall) {
            wasInCall = false
            syncSoon(this)    // the phone's recorder needs a few seconds to save the file
        }
    }

    private var unregister: (() -> Unit)? = null

    private fun watchCalls() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        val tm = getSystemService(TelephonyManager::class.java) ?: return
        unregister = if (Build.VERSION.SDK_INT >= 31) CallWatch31.register(this, tm) { onCallState(it) }
        else CallWatchOld.register(tm) { onCallState(it) }
    }

    private fun unwatchCalls() {
        try { unregister?.invoke() } catch (_: Exception) { }
        unregister = null
    }

    // ------------------------------------------------------------------ live connection
    private fun connect() {
        if (stopped) return
        io.execute {
            val api = Api(this)
            val uid = api.userId
            val token = try { api.freshAccessToken() } catch (e: Exception) { null }
            if (uid == null || token == null) { retryLater(); return@execute }
            val host = BuildConfig.SUPABASE_URL.trimEnd('/').replace("https://", "wss://")
            val url = "$host/realtime/v1/websocket?apikey=${BuildConfig.SUPABASE_ANON_KEY}&vsn=1.0.0"
            socket = Api.http.newWebSocket(Request.Builder().url(url).build(), Listener(uid, token))
        }
    }

    private fun retryLater() {
        if (stopped) return
        main.postDelayed({ connect() }, retryDelayMs)
        retryDelayMs = (retryDelayMs * 2).coerceAtMost(60_000L)
    }

    private inner class Listener(val uid: String, val token: String) : WebSocketListener() {
        private val beat = object : Runnable {
            override fun run() {
                socket?.send(JSONObject().put("topic", "phoenix").put("event", "heartbeat")
                    .put("payload", JSONObject()).put("ref", "${ref++}").toString())
                main.postDelayed(this, 25_000)
            }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            retryDelayMs = 2_000L
            val changes = JSONArray()
                .put(JSONObject().put("event", "*").put("schema", "public").put("table", "alerts")
                    .put("filter", "salesperson_id=eq.$uid"))
                .put(JSONObject().put("event", "INSERT").put("schema", "public").put("table", "call_cards")
                    .put("filter", "salesperson_id=eq.$uid"))
            val payload = JSONObject()
                .put("config", JSONObject().put("postgres_changes", changes))
                .put("access_token", token)
            webSocket.send(JSONObject().put("topic", "realtime:urbanclay-$uid").put("event", "phx_join")
                .put("payload", payload).put("ref", "${ref++}").put("join_ref", "1").toString())
            main.postDelayed(beat, 25_000)
            main.postDelayed({ webSocket.close(4000, "refresh token") }, 50 * 60_000L) // tokens last 1 hour
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val msg = try { JSONObject(text) } catch (e: Exception) { return }
            if (msg.optString("event") != "postgres_changes") return
            val data = msg.optJSONObject("payload")?.optJSONObject("data") ?: return
            val table = data.optString("table")
            val record = data.optJSONObject("record") ?: return
            io.execute {
                val api = Api(this@LiveService)
                try {
                    if (table == "alerts") Notifier.showNewAlerts(this@LiveService, api, uid)
                    if (table == "call_cards") Notifier.showCallCard(this@LiveService, api, record.optString("id"))
                } catch (_: Exception) { }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = done()
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = done()

        private fun done() {
            main.removeCallbacks(beat)
            socket = null
            retryLater()
        }
    }

    companion object {
        const val CHANNEL = "live_status"
        const val NOTIFICATION_ID = 7001

        fun createChannel(ctx: Context) {
            val ch = NotificationChannel(CHANNEL, "Background status", NotificationManager.IMPORTANCE_LOW)
            ch.description = "Shows that UrbanClay Sales is saving calls and watching for messages"
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }

        fun start(ctx: Context) {
            if (!Api(ctx).loggedIn) return
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, LiveService::class.java)) } catch (_: Exception) { }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, LiveService::class.java))
        }

        /** Upload the call's recording now: try after 20 s and again after 75 s (some recorders are slow). */
        fun syncSoon(ctx: Context) {
            val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val wm = WorkManager.getInstance(ctx)
            listOf(20L to "after-call-1", 75L to "after-call-2").forEach { (delay, name) ->
                wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(delay, TimeUnit.SECONDS)
                        .setConstraints(net).build())
            }
        }
    }
}

/** Restarts the live service after the phone reboots or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            LiveService.start(context)
        }
    }
}

@androidx.annotation.RequiresApi(31)
private object CallWatch31 {
    fun register(ctx: Context, tm: TelephonyManager, onState: (Int) -> Unit): () -> Unit {
        val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) = onState(state)
        }
        tm.registerTelephonyCallback(ContextCompat.getMainExecutor(ctx), cb)
        return { tm.unregisterTelephonyCallback(cb) }
    }
}

@Suppress("DEPRECATION")
private object CallWatchOld {
    fun register(tm: TelephonyManager, onState: (Int) -> Unit): () -> Unit {
        val l = object : PhoneStateListener() {
            @Deprecated("Deprecated in Java")
            override fun onCallStateChanged(state: Int, phoneNumber: String?) = onState(state)
        }
        tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
        return { tm.listen(l, PhoneStateListener.LISTEN_NONE) }
    }
}
