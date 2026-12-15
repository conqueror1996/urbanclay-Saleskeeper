package com.urbanclay.sales

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

class MainActivity : ComponentActivity() {
    private val pendingIntent = mutableStateOf<Intent?>(null)
    private var onPermissionsDone: (() -> Unit)? = null
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            onPermissionsDone?.invoke(); onPermissionsDone = null
        }

    fun askPermissions(perms: List<String>, then: () -> Unit) {
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { then(); return }
        onPermissionsDone = then
        permissionLauncher.launch(missing.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingIntent.value = intent
        setContent { UrbanClayTheme { AppRoot(this, pendingIntent.value) { pendingIntent.value = null } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingIntent.value = intent
    }

    override fun onResume() {
        super.onResume()
        if (Api(this).loggedIn) { Jobs.syncNow(this); LiveService.start(this) }
    }

    /** Reads the chat text from WhatsApp's "Export chat" share. Returns (text, title) or null. */
    fun readSharedChat(i: Intent): Pair<String, String>? {
        if (i.action != Intent.ACTION_SEND && i.action != Intent.ACTION_SEND_MULTIPLE) return null
        val title = i.getStringExtra(Intent.EXTRA_SUBJECT) ?: ""
        val uris = mutableListOf<Uri>()
        if (i.action == Intent.ACTION_SEND) {
            IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.add(it) }
        } else {
            IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.addAll(it) }
        }
        val txt = uris.firstOrNull { u ->
            contentResolver.getType(u)?.startsWith("text/") == true || u.toString().lowercase().endsWith(".txt")
        }
        val text = when {
            txt != null -> contentResolver.openInputStream(txt)?.use { it.readBytes().toString(Charsets.UTF_8) }
            else -> i.getStringExtra(Intent.EXTRA_TEXT)
        } ?: return null
        return text to title
    }
}

@Composable
fun AppRoot(activity: MainActivity, incoming: Intent?, consumed: () -> Unit) {
    val api = remember { Api(activity) }
    var loggedIn by remember { mutableStateOf(api.loggedIn) }
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    val nav = remember { Nav(go = { stack.add(it) }, back = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }) }

    LaunchedEffect(incoming, loggedIn) {
        val i = incoming ?: return@LaunchedEffect
        if (!loggedIn) return@LaunchedEffect
        activity.readSharedChat(i)?.let { (text, title) -> stack.add(Screen.Import(text, title)) }
        when (i.getStringExtra("open")) {
            "waiting" -> stack.add(Screen.Waiting)
            "client" -> i.getStringExtra("client_id")?.takeIf { it.isNotBlank() }?.let { stack.add(Screen.Client(it)) }
            "card" -> i.getStringExtra("card_id")?.takeIf { it.isNotBlank() }?.let { stack.add(Screen.Card(it)) }
        }
        consumed()
    }

    Box(Modifier.fillMaxSize().background(Ground).safeDrawingPadding()) {
        if (!loggedIn) {
            LoginScreen(api) {
                loggedIn = true
                CallSync.setBaselineIfNeeded(activity)
                LiveService.start(activity)
                if (!setupComplete(activity)) { stack.clear(); stack.add(Screen.Setup) }
            }
            return@Box
        }
        BackHandler(enabled = stack.size > 1) { nav.back() }
        val current = stack.last()
        val tab = when (current) { Screen.Home -> 0; Screen.Clients -> 1; Screen.Setup -> 2; else -> -1 }
        Column(Modifier.fillMaxSize()) {
          Box(Modifier.weight(1f)) {
            when (val s = current) {
            Screen.Home -> HomeScreen(api, nav)
            Screen.Clients -> ClientsScreen(api, nav)
            is Screen.Card -> CardScreen(api, s.id, nav)
            is Screen.Client -> ClientScreen(api, s.id, nav)
            Screen.Waiting -> WaitingScreen(api, nav)
            Screen.Voice -> VoiceScreen(api, nav) { then -> activity.askPermissions(listOf(Manifest.permission.RECORD_AUDIO), then) }
            Screen.Setup -> SetupScreen(activity, api, nav) { LiveService.stop(activity); api.logout(); loggedIn = false; stack.clear(); stack.add(Screen.Home) }
            is Screen.Import -> ImportScreen(api, s.text, s.title, nav)
            }
          }
          if (tab >= 0) TabBar(tab) { i ->
              stack.clear(); stack.add(when (i) { 0 -> Screen.Home; 1 -> Screen.Clients; else -> Screen.Setup })
          }
        }
    }
}

fun phonePermissions(): List<String> = buildList {
    add(Manifest.permission.READ_CALL_LOG)
    add(Manifest.permission.READ_PHONE_STATE)
    add(Manifest.permission.READ_CONTACTS)
    add(CallSync.audioPermission())
    add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}

fun listenerEnabled(ctx: android.content.Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

/** Is the read-only WhatsApp screen reader (accessibility) switched on? */
fun readerEnabled(ctx: android.content.Context): Boolean {
    val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
    return on.split(':').any { it.startsWith(ctx.packageName + "/") && it.endsWith("WhatsAppScreenReader") }
}

fun setupComplete(ctx: android.content.Context): Boolean =
    listenerEnabled(ctx) && phonePermissions().all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

@Composable
fun SetupScreen(activity: MainActivity, api: Api, nav: Nav, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); tick++ } }   // refresh after returning from phone Settings
    val permsOk = remember(tick) { phonePermissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED } }
    val listenerOk = remember(tick) { listenerEnabled(ctx) }
    val readerOk = remember(tick) { readerEnabled(ctx) }
    val batteryOk = remember(tick) {
        (ctx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
            .isIgnoringBatteryOptimizations(ctx.packageName)
    }
    val lastCall = remember(tick) { CallSync.lastCallNote(ctx) }
    val recordingOk = lastCall?.contains("uploaded") == true
    val lastRead = remember(tick) { ctx.getSharedPreferences("sync", android.content.Context.MODE_PRIVATE).getLong("screen_last_read", 0L) }
    var business by remember { mutableStateOf(Privacy.isBusinessPhone(ctx)) }
    var help by remember { mutableStateOf<String?>(null) }

    help?.let { h ->
        androidx.compose.material3.AlertDialog(onDismissRequest = { help = null }, title = { Text("How to turn it on") },
            text = { Text(h, fontSize = 15.sp, lineHeight = 21.sp) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { help = null }) { Text("OK") } })
    }

    Column(Modifier.fillMaxSize().background(Ground).verticalScroll(rememberScrollState())) {
        LargeTitle("Settings")
        GroupLabel("This phone")
        Group(buildList<@Composable () -> Unit> {
            add { StatusRow("Call recording", recordingOk, if (recordingOk) null else "Phone app › Settings › Call recording › All calls",
                "How") { help = "Open your Phone app › ⋮ › Settings › Call recording › turn on automatic recording for All calls.\n\n" +
                    "This row turns green after your next call is uploaded."; activity.startActivity(Intent(Intent.ACTION_DIAL)) } }
            add { StatusRow("Calls, contacts and mic", permsOk, null, "Allow") {
                activity.askPermissions(phonePermissions()) { tick++; LiveService.start(activity) } } }
            add { StatusRow("WhatsApp messages", listenerOk, null, "Fix") {
                help = "Turn on \"UrbanClay Sales\" under Notification access."
                activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
            add { StatusRow("WhatsApp replies", readerOk, if (readerOk) null else "Saves your replies to clients", "Fix") {
                help = "Tap Installed apps (or Downloaded apps) › UrbanClay WhatsApp replies › On.\n\n" +
                    "Greyed out? Phone Settings › Apps › UrbanClay Sales › ⋮ › Allow restricted settings, then try again.\n\n" +
                    "It only reads the chat open on screen. It never types or sends anything."
                activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
            add { StatusRow("Runs in background", batteryOk, if (batteryOk) null else "realme: Allow background activity and auto launch", "Fix") {
                help = "Battery › Unrestricted (or Don't optimise). On realme also turn on Allow background activity and Allow auto launch, " +
                    "and lock the app in recent apps."
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))) } }
        })

        Spacer(Modifier.height(22.dp))
        Group(buildList<@Composable () -> Unit> { add {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Business phone", fontSize = 17.sp, color = Ink, modifier = Modifier.weight(1f))
                Switch(checked = business, onCheckedChange = { business = it; Privacy.setBusinessPhone(ctx, it); Jobs.syncNow(ctx) })
            }
        } })
        Text(if (business) "Every call and chat is saved, including saved contacts. Mark a person \"Not a client\" to leave them out."
            else "Family and friends saved in your contacts are skipped.",
            fontSize = 13.sp, color = Quiet, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 36.dp, vertical = 8.dp))

        GroupLabel("Last activity")
        Group(buildList<@Composable () -> Unit> {
            add { ListRow("Last call", lastCall ?: "No call checked yet") }
            add { ListRow("Last chat read", if (lastRead == 0L) "Open a client chat in WhatsApp to start"
                else java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(lastRead))) }
        })

        Spacer(Modifier.height(22.dp))
        Group(buildList<@Composable () -> Unit> {
            add { ListRow("Signed in", api.email ?: "") }
            add { ListRow("Sign out", titleColor = Danger) { onLogout() } }
        })
        Text("UrbanClay Sales ${runCatching { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName }.getOrNull() ?: ""}",
            fontSize = 13.sp, color = Quiet, modifier = Modifier.padding(horizontal = 36.dp, vertical = 16.dp))
    }
}

/** A setup row: green tick when working, orange mark plus a Fix button when not. */
@Composable
private fun StatusRow(title: String, ok: Boolean, hint: String?, action: String, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(24.dp).background(if (ok) Good else Amber, androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center) {
            Text(if (ok) "✓" else "!", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, color = Ink)
            if (!ok && hint != null) Text(hint, fontSize = 13.sp, color = Quiet, lineHeight = 17.sp)
        }
        if (!ok) PillButton(action, onFix)
    }
}
