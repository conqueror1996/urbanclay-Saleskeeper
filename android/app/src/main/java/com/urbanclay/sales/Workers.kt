package com.urbanclay.sales

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Uploads new call recordings and any WhatsApp messages waiting offline. Runs every 15 minutes. */
class SyncWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val api = Api(applicationContext)
        if (!api.loggedIn) return Result.success()
        return try {
            Outbox.flush(applicationContext, api)
            Privacy.refresh(applicationContext, api)
            CallSync.run(applicationContext, api)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

/** Shows phone notifications for new alerts (waiting for reply, overdue, promise due). */
class AlertWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val api = Api(applicationContext)
        val uid = api.userId ?: return Result.success()
        return try {
            Notifier.showNewAlerts(applicationContext, api, uid)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

object Jobs {
    fun schedule(ctx: Context) {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val wm = WorkManager.getInstance(ctx)
        wm.enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(net).build())
        wm.enqueueUniquePeriodicWork("alerts", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES).setConstraints(net).build())
    }

    fun syncNow(ctx: Context) {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("sync-now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(net).build())
    }
}

object Notifier {
    const val CHANNEL = "alerts"

    fun createChannel(ctx: Context) {
        val ch = NotificationChannel(CHANNEL, "Client alerts", NotificationManager.IMPORTANCE_HIGH)
        ch.description = "Clients waiting for reply, overdue replies and promises due"
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    fun showCallCard(ctx: Context, api: Api, cardId: String) {
        if (cardId.isBlank()) return
        val c = api.get("call_cards?select=id,next_action,heat,score,clients(name,phone)&id=eq.$cardId").objects().firstOrNull() ?: return
        val who = c.obj("clients").str("name").ifBlank { c.obj("clients").str("phone").ifBlank { "your client" } }
        val heat = c.str("heat").replaceFirstChar { it.uppercase() }
        val open = Intent(ctx, MainActivity::class.java).putExtra("open", "card").putExtra("card_id", cardId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, cardId.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setColor(0xFFB4532A.toInt())
            .setContentTitle("Call card ready: $who" + if (heat.isNotBlank()) " ($heat ${c.optInt("score")})" else "")
            .setContentText("Next: ${c.str("next_action").ifBlank { "open to review" }}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Next: ${c.str("next_action")}"))
            .setContentIntent(pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build()
        val canPost = android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (canPost) try { NotificationManagerCompat.from(ctx).notify(cardId.hashCode(), n) } catch (_: SecurityException) { }
    }

    fun showNewAlerts(ctx: Context, api: Api, uid: String) {
        val prefs = ctx.getSharedPreferences("alerts", Context.MODE_PRIVATE)
        val lastSeen = prefs.getString("last_seen", "1970-01-01T00:00:00Z")!!
        val rows = api.get("alerts?select=*,clients(name,phone)&status=eq.open&salesperson_id=eq.$uid" +
            "&updated_at=gt.${Api.enc(lastSeen)}&order=updated_at.asc").objects()
        if (rows.isEmpty()) return
        val canPost = android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        for (a in rows) {
            val who = a.obj("clients").str("name").ifBlank { a.obj("clients").str("phone").ifBlank { "A client" } }
            val title = when (a.str("kind")) {
                "overdue" -> "Overdue: $who is still waiting"
                "promise_due" -> "Promise due today: $who"
                else -> "$who is waiting for your reply"
            }
            val text = a.str("question").ifBlank { "Open the app to reply" }
            val open = Intent(ctx, MainActivity::class.java)
                .putExtra("open", if (a.str("kind") == "promise_due") "client" else "waiting")
                .putExtra("client_id", a.str("client_id"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(ctx, a.str("id").hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFFB4532A.toInt())
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(
                    if (a.str("suggested_reply").isNotBlank()) "$text\n\nSuggested reply: ${a.str("suggested_reply")}" else text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            if (canPost) {
                try { NotificationManagerCompat.from(ctx).notify(a.str("id").hashCode(), n) } catch (_: SecurityException) { }
            }
        }
        prefs.edit().putString("last_seen", rows.last().str("updated_at")).apply()
    }
}
