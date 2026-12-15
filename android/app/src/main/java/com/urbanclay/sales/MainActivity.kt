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
                if (!setupComplete(activity)) stack.add(Screen.Setup)
            }
            return@Box
        }
        BackHandler(enabled = stack.size > 1) { nav.back() }
        when (val s = stack.last()) {
            Screen.Home -> HomeScreen(api, nav)
            is Screen.Card -> CardScreen(api, s.id, nav)
            is Screen.Client -> ClientScreen(api, s.id, nav)
            Screen.Waiting -> WaitingScreen(api, nav)
            Screen.Voice -> VoiceScreen(api, nav) { then -> activity.askPermissions(listOf(Manifest.permission.RECORD_AUDIO), then) }
            Screen.Setup -> SetupScreen(activity, api, nav) { LiveService.stop(activity); api.logout(); loggedIn = false; stack.clear(); stack.add(Screen.Home) }
            is Screen.Import -> ImportScreen(api, s.text, s.title, nav)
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
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); tick++ } }   // refresh ticks after returning from Settings
    val permsOk = remember(tick) { phonePermissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED } }
    val listenerOk = remember(tick) { listenerEnabled(ctx) }
    val readerOk = remember(tick) { readerEnabled(ctx) }
    val batteryOk = remember(tick) {
        (ctx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
            .isIgnoringBatteryOptimizations(ctx.packageName)
    }
    val recordingOk = remember(tick) { CallSync.lastCallNote(ctx)?.contains("uploaded") == true }

    Column(Modifier.fillMaxSize().background(Ground)) {
        Header("Phone setup", "One time, about 2 minutes", onBack = nav.back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Step("1. Turn on call recording", recordingOk,
                "In your Phone app: Settings › Call recording › Record all calls automatically. " +
                    "Tell clients: \"Ye call quality ke liye record ho rahi hai.\"") {
                activity.startActivity(Intent(Intent.ACTION_DIAL))
            }
            Step("2. Allow calls, contacts, audio, mic and notifications", permsOk,
                "Lets the app find each call recording and show alerts.") {
                activity.askPermissions(phonePermissions()) { tick++; LiveService.start(activity) }
            }
            Step("3. Allow WhatsApp message capture", listenerOk,
                "Settings opens: turn on \"UrbanClay Sales\" under Notification access. " +
                    "Only messages from your clients and from unsaved numbers are saved. " +
                    "Family and friends saved in your contacts are never captured, and group chats are skipped.") {
                activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            Step("3b. Capture your WhatsApp replies too", readerOk,
                "Settings opens: tap \"Installed apps\" (or \"Downloaded apps\") > \"UrbanClay WhatsApp replies\" > turn on. " +
                    "It only reads the chat open on screen, so your replies and messages read inside a chat are saved. " +
                    "It never types or sends anything. If the switch is greyed out: App info > UrbanClay Sales > ⋮ > " +
                    "\"Allow restricted settings\", then try again.") {
                activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            Step("4. Keep the app running in the background", batteryOk,
                "Settings opens: set battery to \"Unrestricted\" / \"Don't optimise\" for UrbanClay Sales. " +
                    "On realme also turn on \"Allow background activity\" and \"Allow auto launch\".") {
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            }
            var business by remember { mutableStateOf(Privacy.isBusinessPhone(ctx)) }
            Section("5. This is a business phone", accent = false) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (business) "On: every call and WhatsApp chat is saved, including saved contacts. " +
                            "Tap \"Not a client\" on anyone personal to exclude them."
                        else "Off: saved contacts who are not clients (family, friends) are skipped.",
                        fontSize = 13.sp, color = Ink, modifier = Modifier.weight(1f))
                    Switch(checked = business, onCheckedChange = { business = it; Privacy.setBusinessPhone(ctx, it); Jobs.syncNow(ctx) })
                }
            }
            val lastCall = remember(tick) { CallSync.lastCallNote(ctx) }
            Section("Last call", accent = false) {
                Text(lastCall ?: "No call checked yet.", fontSize = 13.sp, color = Ink)
            }
            val lastRead = remember(tick) { ctx.getSharedPreferences("sync", android.content.Context.MODE_PRIVATE).getLong("screen_last_read", 0L) }
            Section("WhatsApp replies capture", accent = false) {
                Text(when {
                    !readerOk -> "Off: turn on step 3b to save your replies."
                    lastRead == 0L -> "On. Open any client chat in WhatsApp to start."
                    else -> "On · last client chat read " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(lastRead))
                }, fontSize = 13.sp, color = Ink)
            }
            Text("Signed in as ${api.email ?: ""}", fontSize = 13.sp, color = Quiet, modifier = Modifier.padding(top = 12.dp))
            SecondaryButton("Sign out") { onLogout() }
        }
        PrimaryButton("Done", Modifier.fillMaxWidth().padding(16.dp)) { nav.back() }
    }
}

@Composable
private fun Step(title: String, done: Boolean, help: String, onClick: () -> Unit) {
    Section(title, accent = !done) {
        Text(help, fontSize = 13.sp, color = Ink)
        if (done) {
            Text("Done ✓", color = Good, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            SecondaryButton("Check again") { onClick() }
        } else PrimaryButton("Open", Modifier.fillMaxWidth()) { onClick() }
    }
}
