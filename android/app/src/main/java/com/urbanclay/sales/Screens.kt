package com.urbanclay.sales

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

sealed class Screen {
    data object Home : Screen()
    data object Clients : Screen()
    data class Card(val id: String) : Screen()
    data class Client(val id: String) : Screen()
    data object Waiting : Screen()
    data object Voice : Screen()
    data object Setup : Screen()
    data class Import(val text: String, val title: String) : Screen()
}

class Nav(val go: (Screen) -> Unit, val back: () -> Unit)

class NotOnTeam : Exception("This login is not on the team yet")

private val pageModifier = Modifier.fillMaxSize().background(Ground)

// ------------------------------------------------------------------ Login
@Composable
fun LoginScreen(api: Api, onDone: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(pageModifier.padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("UrbanClay Sales", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text("Sign in with the email your manager set up", fontSize = 14.sp, color = Quiet)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
        if (error != null) Text(error!!, color = Danger, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(20.dp))
        PrimaryButton(if (busy) "Signing in…" else "Sign in", Modifier.fillMaxWidth(), enabled = !busy) {
            busy = true; error = null
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { api.login(email, password) } }
                busy = false
                r.onSuccess { onDone() }.onFailure { error = it.message }
            }
        }
    }
}

// ------------------------------------------------------------------ Today
fun heatColor(heat: String): Color = when (heat) { "hot" -> Danger; "warm" -> Amber; else -> Color(0xFF8E8E93) }

fun timeLabel(iso: String): String {
    val t = parseInstant(iso) ?: return ""
    val z = t.atZone(java.time.ZoneId.systemDefault())
    return if (z.toLocalDate() == LocalDate.now()) z.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH))
    else z.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))
}

fun clientName(c: JSONObject): String = c.str("name").ifBlank { c.str("phone").ifBlank { "Unknown" } }

/** Mark an alert handled (and log a WhatsApp reply when one was sent). */
fun handleAlert(api: Api, a: JSONObject, replyText: String? = null) {
    api.update("alerts", "id=eq.${a.str("id")}", JSONObject().put("status", "handled").put("updated_at", Instant.now().toString()))
    if (replyText != null) {
        val phone = a.obj("clients").str("phone")
        api.insert("interactions", JSONObject().put("salesperson_id", api.userId).put("client_id", a.str("client_id"))
            .put("kind", "wa_reply").put("direction", "out").put("phone", phone.ifBlank { null } ?: JSONObject.NULL)
            .put("body", replyText).put("occurred_at", Instant.now().toString()).put("status", "done"))
    }
}

@Composable
fun HomeScreen(api: Api, nav: Nav) {
    val ctx = LocalContext.current
    val uid = api.userId ?: ""
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { Jobs.syncNow(ctx); while (true) { delay(30_000); tick++ } }
    val scope = rememberCoroutineScope()
    val data by load(tick) {
        runCatching { Privacy.refresh(ctx, api) }
        if (api.get("team?select=id&id=eq.$uid").length() == 0) throw NotOnTeam()
        val alerts = api.get("alerts?select=*,clients(name,phone)&status=eq.open&salesperson_id=eq.$uid" +
            "&order=waiting_since.asc.nullslast").objects()
        val busy = api.get("interactions?select=id&salesperson_id=eq.$uid&status=in.(new,uploaded,processing)" +
            "&kind=in.(call,voice_note,wa_export,web_lead)").length()
        val cards = api.get("call_cards?select=id,summary,created_at,heat,card,client_id,clients(name,phone)" +
            "&salesperson_id=eq.$uid&order=created_at.desc&limit=20").objects()
        Triple(alerts, busy, cards)
    }
    fun act(a: JSONObject, reply: String? = null) {
        scope.launch { withContext(Dispatchers.IO) { runCatching { handleAlert(api, a, reply) } }; tick++ }
    }

    Box(pageModifier) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val today = LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM", java.util.Locale.ENGLISH))
            LargeTitle("Today", today)
            val r = data
            if (r == null) { Loading(); return@Column }
            if (r.exceptionOrNull() is NotOnTeam) {
                Box(Modifier.padding(16.dp)) {
                    Section("Not linked to the team yet", accent = true) {
                        Text("You're signed in as ${api.email ?: ""}, but this login isn't on the UrbanClay sales team yet. " +
                            "Ask your manager to add your email. This screen updates by itself once you're added.",
                            fontSize = 15.sp, color = Ink, lineHeight = 21.sp)
                    }
                }
                return@Column
            }
            r.exceptionOrNull()?.let { ErrorText(it); return@Column }
            val (alerts, busy, cards) = r.getOrThrow()

            GroupLabel(if (alerts.isEmpty()) "Needs you" else "Needs you · ${alerts.size}")
            Group(buildList<@Composable () -> Unit> {
                if (alerts.isEmpty()) add { ListRow("All caught up", "No client is waiting for you") }
                for (a in alerts.take(8)) add {
                    val client = a.obj("clients")
                    val phone = client.str("phone")
                    val kind = a.str("kind")
                    val web = a.str("question").startsWith("New website enquiry")
                    val sub = (if (kind == "promise_due") "Promise due: " else "") + a.str("question").take(70) +
                        (a.str("waiting_since").takeIf { it.isNotBlank() }?.let { " · " + ago(it) } ?: "")
                    ListRow(clientName(client), sub, dot = if (kind == "overdue") Danger else Amber,
                        action = when { kind == "promise_due" -> "Done"; web || a.str("suggested_reply").isBlank() -> "Call"; else -> "Reply" },
                        onAction = {
                            when {
                                kind == "promise_due" -> act(a)
                                web || a.str("suggested_reply").isBlank() -> {
                                    if (phone.isNotBlank()) ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                                    act(a)
                                }
                                else -> { openWhatsApp(ctx, phone, a.str("suggested_reply")); act(a, a.str("suggested_reply")) }
                            }
                        },
                        onClick = { if (a.str("client_id").isNotBlank()) nav.go(Screen.Client(a.str("client_id"))) })
                }
                if (alerts.size > 8) add { ListRow("See all ${alerts.size}", chevron = true) { nav.go(Screen.Waiting) } }
            })
            if (busy > 0) Text("$busy conversation${if (busy > 1) "s" else ""} being written up by the AI…", fontSize = 13.sp,
                color = Quiet, modifier = Modifier.padding(start = 36.dp, top = 8.dp))

            GroupLabel("Recent calls")
            Group(buildList<@Composable () -> Unit> {
                if (cards.isEmpty()) add { ListRow("No calls yet", "Your next recorded call appears here") }
                for (c in cards) add {
                    val card = c.obj("card")
                    val pm = card.obj("product_match")
                    val area = card.obj("site").str("area_sqft").substringBefore('.')
                    val sub = listOf(pm.str("series"), if (area.isNotBlank()) "$area sq ft" else "").filter { it.isNotBlank() }
                        .joinToString(" · ").ifBlank { c.str("summary").take(60) }
                    ListRow(clientName(c.obj("clients")), sub, dot = heatColor(c.str("heat")), value = timeLabel(c.str("created_at")),
                        chevron = true) { nav.go(Screen.Card(c.str("id"))) }
                }
            })
            Spacer(Modifier.height(110.dp))
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(20.dp).size(60.dp).background(Clay, CircleShape)
            .clickable { nav.go(Screen.Voice) }, contentAlignment = Alignment.Center) {
            MicGlyph(Color.White)
        }
    }
}

/** Simple microphone drawing (no icon library needed). */
@Composable
fun MicGlyph(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(width = 22.dp, height = 28.dp)) {
        val w = size.width; val h = size.height; val sw = 2.2.dp.toPx()
        drawRoundRect(color, topLeft = androidx.compose.ui.geometry.Offset(w * 0.3f, 0f),
            size = androidx.compose.ui.geometry.Size(w * 0.4f, h * 0.58f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.2f), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawArc(color, 0f, 180f, false, topLeft = androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.18f),
            size = androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.6f), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawLine(color, androidx.compose.ui.geometry.Offset(w / 2, h * 0.78f), androidx.compose.ui.geometry.Offset(w / 2, h), sw)
    }
}

// ------------------------------------------------------------------ Clients
@Composable
fun ClientsScreen(api: Api, nav: Nav) {
    var tick by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val data by load(tick) {
        api.get("clients?select=id,name,phone,stage,heat,lead_score,city&blocked=is.false" +
            "&order=last_contact_at.desc.nullslast&limit=300").objects()
    }
    if (adding) AddClientDialog(api, onDone = { adding = false; tick++ })
    Column(pageModifier.verticalScroll(rememberScrollState())) {
        LargeTitle("Clients") { PillButton("+ Add") { adding = true } }
        androidx.compose.foundation.text.BasicTextField(query, { query = it }, singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp, color = Ink),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
                .background(Color(0xFFE3E3E8), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            decorationBox = { inner -> Box { if (query.isEmpty()) Text("Search name or number", fontSize = 17.sp, color = Quiet); inner() } })
        val list = data?.getOrNull()
        if (data == null) { Loading(); return@Column }
        if (list == null) { ErrorText(data?.exceptionOrNull()); return@Column }
        val q = query.trim().lowercase()
        val shown = list.filter { q.isEmpty() || it.str("name").lowercase().contains(q) || it.str("phone").contains(q) }
        GroupLabel("${shown.size} client${if (shown.size == 1) "" else "s"}")
        Group(buildList<@Composable () -> Unit> {
            if (shown.isEmpty()) add { ListRow("No clients found") }
            for (c in shown.take(150)) add {
                ListRow(clientName(c), listOf(c.str("stage"), c.str("city")).filter { it.isNotBlank() }.joinToString(" · "),
                    dot = heatColor(c.str("heat")), chevron = true) { nav.go(Screen.Client(c.str("id"))) }
            }
        })
        Spacer(Modifier.height(24.dp))
    }
}

/** Save a client by hand so their WhatsApp messages and calls are captured from the first message. */
@Composable
fun AddClientDialog(api: Api, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDone,
        title = { Text("Add client") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Their calls and WhatsApp messages will be saved to their file.", fontSize = 13.sp, color = Quiet)
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text("Mobile number") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                if (error != null) Text(error!!, color = Danger, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = click@{
                val p = Phone.normalize(phone)
                if (p == null || name.isBlank()) { error = "Enter a name and a 10-digit mobile number"; return@click }
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            api.insert("clients", JSONObject().put("name", name.trim()).put("phone", p).put("owner_id", api.userId!!))
                        }
                    }
                    r.onSuccess { Privacy.addClient(ctx, p, name); onDone() }
                        .onFailure { error = if (it is ApiException && it.code == 409) "This number is already a client" else it.message }
                }
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } })
}

/** "Not a client": stop capturing this person and delete their saved WhatsApp messages. */
@Composable
fun NotClientDialog(api: Api, clientId: String, phone: String, name: String, onDismiss: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Not a client?") },
        text = {
            Text("${name.ifBlank { phone }} will never be captured again, and their saved WhatsApp messages " +
                "will be deleted. Use this for family, friends and personal contacts.", fontSize = 14.sp)
        },
        confirmButton = {
            TextButton(onClick = {
                Privacy.block(ctx, phone, name)
                scope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching { api.update("clients", "id=eq.$clientId", JSONObject().put("blocked", true)) }
                    }
                    onDone()
                }
            }) { Text("Not a client", color = Danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Clay)
    }
}

// ------------------------------------------------------------------ Call note
@Composable
fun CardScreen(api: Api, id: String, nav: Nav) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val data by load(tick) {
        api.get("call_cards?select=*,clients(name,phone,stage,client_type,city)&id=eq.$id").objects().firstOrNull()
    }
    var editing by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val row = data?.getOrNull()
    fun save(patch: JSONObject) {
        scope.launch { withContext(Dispatchers.IO) { runCatching { api.update("call_cards", "id=eq.$id", patch) } }; tick++ }
    }

    Column(pageModifier.verticalScroll(rememberScrollState())) {
        val client = row?.obj("clients") ?: JSONObject()
        BackLink(if (row == null) "Back" else clientName(client)) { nav.back() }
        if (data == null) { Loading(); return@Column }
        if (row == null) { ErrorText(data?.exceptionOrNull() ?: Exception("Note not found")); return@Column }
        val card = row.obj("card")
        val pm = card.obj("product_match")
        val nba = card.obj("next_best_action")
        val ns = card.obj("next_step")
        val phone = client.str("phone")

        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Call note · ${shortDate(row.str("created_at"))} ${timeLabel(row.str("created_at")).takeIf { it.contains(":") } ?: ""}",
                fontSize = 13.sp, color = Quiet, fontWeight = FontWeight.Medium)
            Text(row.str("summary"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink, lineHeight = 28.sp)
        }

        val area = card.obj("site").str("area_sqft").substringBefore('.')
        val win = if (card.has("win_probability") && !card.isNull("win_probability")) card.optInt("win_probability") else null
        val facts = listOf(
            "Product" to pm.str("series").ifBlank { pm.str("category") },
            "Colour" to pm.str("finish"),
            "Area" to if (area.isNotBlank()) "$area sq ft" else "",
            "Quote" to quoteShort(card.obj("quote")),
            "Chance to close" to listOfNotNull(win?.let { "$it%" }, row.str("heat").replaceFirstChar { it.uppercase() }.ifBlank { null }).joinToString(" · "),
        ).filter { it.second.isNotBlank() }
        Spacer(Modifier.height(18.dp))
        Group(buildList<@Composable () -> Unit> { for ((k, v) in facts) add {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(k, fontSize = 17.sp, color = Quiet)
                Text(v, fontSize = 17.sp, color = if (k == "Chance to close" && row.str("heat") == "hot") Danger else Ink,
                    fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
            }
        } })

        val action = nba.str("action").ifBlank { row.str("next_action").ifBlank { ns.str("action") } }
        val whenIso = nba.str("when").ifBlank { ns.str("due") }
        if (action.isNotBlank() || nba.str("say_this").isNotBlank()) {
            Spacer(Modifier.height(20.dp))
            NextStepCard(action, whenIso, nba.str("say_this"), phone)
        }

        Spacer(Modifier.height(20.dp))
        Group(buildList<@Composable () -> Unit> { add {
            ExpandRow("All details", "Why, risks, promises") {
                if (nba.str("why").isNotBlank()) Detail("Why this step", nba.str("why"))
                val nd = card.obj("next_decision")
                if (nd.str("what").isNotBlank()) Detail("Client decides", nd.str("what") +
                    (nd.str("by_when").takeIf { it.isNotBlank() }?.let { " (by ${shortDate(it)})" } ?: ""))
                Detail("Stage", "${client.str("stage")} → ${row.str("suggested_stage")}")
                if (pm.str("reason").isNotBlank()) Detail("Why this product", pm.str("reason") +
                    (pm.str("alternative").takeIf { it.isNotBlank() }?.let { ". Also consider: $it" } ?: ""))
                val plan = card.optJSONArray("product_plan")
                if (plan != null && plan.length() > 0) Detail("Product plan", plan.objects().joinToString("\n") {
                    "${it.str("place")}: ${it.str("product")}${it.str("finish").takeIf { f -> f.isNotBlank() }?.let { f -> " · $f" } ?: ""}" })
                card.optJSONArray("close_plan")?.let { a -> if (a.length() > 0) Detail("Path to the order",
                    (0 until a.length()).joinToString("\n") { "${it + 1}. ${a.getString(it)}" }) }
                card.optJSONArray("deal_risks")?.let { a -> if (a.length() > 0) Detail("Risks",
                    (0 until a.length()).joinToString("\n") { "• ${a.getString(it)}" }) }
                card.optJSONArray("promises")?.objects()?.takeIf { it.isNotEmpty() }?.let { ps -> Detail("Promises", ps.joinToString("\n") {
                    "${if (it.str("by") == "us") "We" else "Client"}: ${it.str("what")}" +
                        (it.str("due").takeIf { d -> d.isNotBlank() }?.let { d -> " · ${shortDate(d)}" } ?: "") }) }
                card.optJSONArray("objections")?.objects()?.takeIf { it.isNotEmpty() }?.let { os -> Detail("Objections",
                    os.joinToString("\n") { "${it.str("type")}: ${it.str("detail")}" }) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Edit stage or step") { editing = true }
                    SecondaryButton("Client file") { nav.go(Screen.Client(row.str("client_id"))) }
                }
            }
        } })

        Spacer(Modifier.height(18.dp))
        when (row.str("feedback")) {
            "right" -> Text("✓ Marked as right. Thank you.", fontSize = 15.sp, color = Good,
                modifier = Modifier.padding(horizontal = 20.dp))
            "wrong" -> Text("Reported: ${row.str("feedback_note")}", fontSize = 15.sp, color = Danger,
                modifier = Modifier.padding(horizontal = 20.dp))
            else -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("✓ Note is right", Modifier.weight(1f)) {
                    save(JSONObject().put("feedback", "right").put("feedback_at", Instant.now().toString())
                        .put("confirmed", true).put("confirmed_at", Instant.now().toString()))
                }
                SecondaryButton("Something's wrong", Modifier.weight(1f)) { reporting = true }
            }
        }
        Spacer(Modifier.height(32.dp))
    }

    if (editing && row != null) {
        EditCardDialog(row.str("suggested_stage"), row.str("next_action"), onDismiss = { editing = false }) { stage, action ->
            editing = false
            save(JSONObject().put("suggested_stage", stage).put("next_action", action))
        }
    }
    if (reporting) {
        var note by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { reporting = false },
            title = { Text("What's wrong?") },
            text = { OutlinedTextField(note, { note = it }, label = { Text("e.g. area is 800, not 600") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = {
                reporting = false
                save(JSONObject().put("feedback", "wrong").put("feedback_note", note.trim()).put("feedback_at", Instant.now().toString()))
            }) { Text("Send") } },
            dismissButton = { TextButton(onClick = { reporting = false }) { Text("Cancel") } })
    }
}

@Composable
private fun Detail(label: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label.uppercase(), fontSize = 12.sp, color = Quiet, fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp)
        Text(text, fontSize = 15.sp, color = Ink, lineHeight = 21.sp)
    }
}

/** The one next step: what to do, the words to use, one button. */
@Composable
fun NextStepCard(action: String, whenIso: String, sayThis: String, phone: String) {
    val ctx = LocalContext.current
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("NEXT STEP" + (whenIso.takeIf { it.isNotBlank() }?.let { " · ${shortDate(it).uppercase()}" } ?: ""),
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Clay, letterSpacing = 0.3.sp)
        if (action.isNotBlank()) Text(action, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink, lineHeight = 22.sp)
        if (sayThis.isNotBlank()) {
            Text("“$sayThis”", fontSize = 15.sp, color = Color(0xFF3A3A3C), lineHeight = 21.sp,
                modifier = Modifier.fillMaxWidth().background(Ground, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp))
            BigButton("Send on WhatsApp") { openWhatsApp(ctx, phone, sayThis) }
        }
        if (phone.isNotBlank()) Text("Call instead", fontSize = 15.sp, color = Clay, fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.CenterHorizontally).clickable {
                ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) }.padding(6.dp))
    }
}

fun quoteShort(q: JSONObject): String {
    val arr = q.optJSONArray("total_range")
    val pcs = if (q.has("pieces") && !q.isNull("pieces")) " · ~%,d pcs".format(q.optLong("pieces")) else ""
    return when {
        q.has("total") && !q.isNull("total") -> "₹%,d".format(q.getLong("total")) + pcs
        arr != null && arr.length() == 2 -> "₹%,d – %,d".format(arr.getLong(0), arr.getLong(1)) + pcs
        else -> ""
    }
}

fun quoteText(q: JSONObject): String {
    val arr = q.optJSONArray("total_range")
    return when {
        q.has("total") && !q.isNull("total") -> "₹ %,d  (%s)".format(q.getLong("total"), q.str("note"))
        arr != null && arr.length() == 2 -> "₹ %,d – %,d  (%s)".format(arr.getLong(0), arr.getLong(1), q.str("note"))
        else -> q.str("note").ifBlank { "Need area and product" }
    }
}

@Composable
private fun FlowTags(tags: List<String>) {
    // Simple wrap: two tags per row keeps it readable on small phones
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { pair.forEach { Tag(it) } }
        }
    }
}

@Composable
private fun ListSection(title: String, items: List<String>?) {
    if (items.isNullOrEmpty()) return
    Section(title) { items.forEach { Text("• $it", fontSize = 13.sp, color = Ink) } }
}

@Composable
private fun EditCardDialog(stage: String, action: String, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var s by remember { mutableStateOf(stage) }
    var a by remember { mutableStateOf(action) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Edit call card") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(a, { a = it }, label = { Text("Next step") }, modifier = Modifier.fillMaxWidth())
                Text("Stage", fontSize = 13.sp, color = Quiet)
                Column(Modifier.height(220.dp).verticalScroll(rememberScrollState())) {
                    STAGES.forEach { st ->
                        Text((if (st == s) "● " else "○ ") + st, fontSize = 15.sp,
                            color = if (st == s) ClayDark else Ink,
                            modifier = Modifier.fillMaxWidth().clickable { s = st }.padding(vertical = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(s, a) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

// ------------------------------------------------------------------ Client
@Suppress("UNCHECKED_CAST")
@Composable
fun ClientScreen(api: Api, id: String, nav: Nav) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val data by load(tick) {
        val client = api.get("clients?id=eq.$id").objects().firstOrNull() ?: JSONObject()
        val req = api.get("requirements?client_id=eq.$id").objects().firstOrNull() ?: JSONObject()
        val promises = api.get("promises?client_id=eq.$id&order=created_at.desc").objects()
        val cards = api.get("call_cards?select=id,summary,created_at,suggested_stage,card&client_id=eq.$id&order=created_at.desc").objects()
        val msgs = api.get("interactions?select=kind,body,occurred_at,direction&client_id=eq.$id" +
            "&kind=in.(wa_message,wa_reply,web_lead)&order=occurred_at.desc&limit=20").objects()
        listOf(client, req, promises, cards, msgs)
    }
    val v = data?.getOrNull()
    var blocking by remember { mutableStateOf(false) }
    if (blocking) {
        val c = (v?.get(0) as JSONObject?) ?: JSONObject()
        NotClientDialog(api, id, c.str("phone"), c.str("name"), onDismiss = { blocking = false },
            onDone = { blocking = false; nav.back() })
    }
    Column(pageModifier.verticalScroll(rememberScrollState())) {
        BackLink("Back") { nav.back() }
        if (data == null) { Loading(); return@Column }
        if (v == null) { ErrorText(data?.exceptionOrNull()); return@Column }
        val client = v[0] as JSONObject
        val profile = (v[1] as JSONObject).obj("profile")
        val brief = profile.obj("brief")
        val promises = v[2] as List<JSONObject>
        val cards = v[3] as List<JSONObject>
        val msgs = v[4] as List<JSONObject>
        val phone = client.str("phone")
        val name = clientName(client)

        // Header: like a phone contact card
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val initials = name.split(" ").filter { it.isNotBlank() && it[0].isLetter() }.take(2).joinToString("") { it.take(1).uppercase() }
            Box(Modifier.size(72.dp).background(Color(0xFFD1CBC4), CircleShape), contentAlignment = Alignment.Center) {
                Text(initials.ifBlank { "#" }, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
            Text(name, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink)
            val sub = listOf(client.str("client_type"), client.str("city"), phone).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, fontSize = 15.sp, color = Quiet)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(client.str("stage").ifBlank { "Enquiry" }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                    modifier = Modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
                if (client.str("heat").isNotBlank()) Text(client.str("heat").replaceFirstChar { it.uppercase() } +
                    (if (client.has("lead_score") && !client.isNull("lead_score")) " · ${client.optInt("lead_score")}" else ""),
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = heatColor(client.str("heat")),
                    modifier = Modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally)) {
            RoundAction("Call", "✆") { if (phone.isNotBlank()) ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) }
            RoundAction("WhatsApp", "✉") { openWhatsApp(ctx, phone, "") }
            RoundAction("Note", "✎") { nav.go(Screen.Voice) }
        }

        // The one next step
        val connect = brief.obj("connect")
        val lastNba = cards.firstOrNull()?.obj("card")?.obj("next_best_action") ?: JSONObject()
        val action = connect.str("action").ifBlank { lastNba.str("action") }
        val say = connect.str("message").ifBlank { lastNba.str("say_this") }
        if (action.isNotBlank() || say.isNotBlank()) {
            Spacer(Modifier.height(22.dp))
            NextStepCard(action, connect.str("when").ifBlank { lastNba.str("when") }, say, phone)
        }

        // Everything else: one tap away
        val asked = brief.optJSONArray("asked")?.objects() ?: emptyList()
        val open = asked.count { !it.optBoolean("answered") }
        val plan = brief.obj("products").optJSONArray("plan")?.objects() ?: emptyList()
        val toAsk = brief.optJSONArray("to_ask")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        Spacer(Modifier.height(20.dp))
        Group(buildList<@Composable () -> Unit> {
            if (brief.str("client_wants").isNotBlank()) add {
                ListRow("What they want", brief.str("client_wants"))
            }
            add {
                ExpandRow("Questions", when { asked.isEmpty() -> "None yet"; open > 0 -> "$open open"; else -> "All answered" },
                    valueColor = if (open > 0) Danger else Quiet, startOpen = open > 0) {
                    if (asked.isEmpty()) Text("No questions yet.", fontSize = 15.sp, color = Quiet)
                    asked.sortedBy { it.optBoolean("answered") }.forEach { q ->
                        val done = q.optBoolean("answered")
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(if (done) "✓" else "?", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (done) Good else Danger,
                                modifier = Modifier.width(16.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(q.str("q"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                                if (q.str("answer").isNotBlank()) Text(q.str("answer"), fontSize = 14.sp, color = Quiet, lineHeight = 19.sp)
                                if (!done && q.str("answer").isNotBlank() && phone.isNotBlank())
                                    Text("Send this answer", fontSize = 14.sp, color = Clay, fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickable { openWhatsApp(ctx, phone, q.str("answer")) }.padding(vertical = 4.dp))
                            }
                        }
                    }
                }
            }
            add {
                ExpandRow("Product plan", if (plan.isEmpty()) brief.obj("products").str("recommended").ifBlank { "Not yet" }
                    else "${plan.size} place${if (plan.size > 1) "s" else ""}") {
                    plan.forEach { p ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(p.str("place").replaceFirstChar { it.uppercase() }, fontSize = 13.sp, color = Clay, fontWeight = FontWeight.SemiBold)
                            Text(p.str("product") + (p.str("finish").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                            if (p.str("why").isNotBlank()) Text(p.str("why"), fontSize = 14.sp, color = Quiet, lineHeight = 19.sp)
                        }
                    }
                    val pr = brief.obj("products")
                    if (pr.str("colours_liked").isNotBlank()) Detail("Likes", pr.str("colours_liked"))
                    if (pr.str("colours_disliked").isNotBlank()) Detail("Dislikes", pr.str("colours_disliked"))
                    if (pr.str("alternative").isNotBlank()) Detail("Also consider", pr.str("alternative"))
                }
            }
            if (toAsk.isNotEmpty()) add {
                ExpandRow("Still to ask", "${toAsk.size}") { toAsk.forEach { Text("• $it", fontSize = 15.sp, color = Ink, lineHeight = 21.sp) } }
            }
            if (promises.isNotEmpty()) add {
                ExpandRow("Promises", "${promises.count { !it.optBoolean("done") }} open") {
                    promises.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = p.optBoolean("done"), onCheckedChange = { done ->
                                scope.launch {
                                    withContext(Dispatchers.IO) { runCatching { api.update("promises", "id=eq.${p.str("id")}", JSONObject().put("done", done)) } }
                                    tick++
                                }
                            })
                            Text("${if (p.str("by_party") == "us") "We" else "Client"}: ${p.str("what")}" +
                                (p.str("due_date").takeIf { it.isNotBlank() }?.let { " · ${shortDate(it)}" } ?: ""), fontSize = 15.sp, color = Ink)
                        }
                    }
                }
            }
            add {
                ExpandRow("History", "${cards.size} call${if (cards.size == 1) "" else "s"} · ${msgs.size} chat${if (msgs.size == 1) "" else "s"}") {
                    if (cards.isEmpty() && msgs.isEmpty()) Text("No history yet", fontSize = 15.sp, color = Quiet)
                    cards.forEach { c ->
                        Column(Modifier.fillMaxWidth().clickable { nav.go(Screen.Card(c.str("id"))) }.padding(vertical = 2.dp)) {
                            Text("${shortDate(c.str("created_at"))} · Call ›", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Clay)
                            Text(c.str("summary"), fontSize = 14.sp, color = Ink, lineHeight = 19.sp)
                        }
                    }
                    msgs.forEach { m ->
                        val who = when { m.str("kind") == "web_lead" -> "Website"; m.str("direction") == "out" -> "You"; else -> "Client" }
                        Text("${shortDate(m.str("occurred_at"))} · $who: ${m.str("body").take(160)}", fontSize = 14.sp, color = Ink, lineHeight = 19.sp)
                    }
                }
            }
        })
        Spacer(Modifier.height(20.dp))
        Group(buildList<@Composable () -> Unit> { add { ListRow("Not a client", titleColor = Danger) { blocking = true } } })
        Spacer(Modifier.height(32.dp))
    }
}

// ------------------------------------------------------------------ Waiting for reply
@Composable
fun WaitingScreen(api: Api, nav: Nav) {
    val ctx = LocalContext.current
    val uid = api.userId ?: ""
    var tick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val data by load(tick) {
        api.get("alerts?select=*,clients(name,phone)&status=eq.open&salesperson_id=eq.$uid&order=waiting_since.asc.nullslast").objects()
    }
    fun act(alert: JSONObject, status: String, extra: JSONObject.() -> Unit = {}, then: (() -> Unit)? = null) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    api.update("alerts", "id=eq.${alert.str("id")}",
                        JSONObject().put("status", status).put("updated_at", Instant.now().toString()).apply(extra))
                    then?.invoke()
                }
            }
            tick++
        }
    }

    var blocking by remember { mutableStateOf<JSONObject?>(null) }
    blocking?.let { b ->
        NotClientDialog(api, b.str("client_id"), b.obj("clients").str("phone"), b.obj("clients").str("name"),
            onDismiss = { blocking = null }, onDone = { blocking = null; tick++ })
    }
    Column(pageModifier) {
        val list = data?.getOrNull()
        Header("Waiting for your reply", list?.let { "${it.size} open" }, onBack = nav.back)
        if (data == null) { Loading(); return@Column }
        if (list == null) { ErrorText(data?.exceptionOrNull()); return@Column }
        if (list.isEmpty()) { Text("All caught up. No client is waiting.", color = Quiet, modifier = Modifier.padding(16.dp)); return@Column }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (a in list) {
                val client = a.obj("clients")
                val name = client.str("name").ifBlank { client.str("phone").ifBlank { "Client" } }
                val overdue = a.str("kind") == "overdue"
                var reply by remember(a.str("id"), a.str("suggested_reply")) { mutableStateOf(a.str("suggested_reply")) }
                Section(if (a.str("kind") == "promise_due") "Promise due · $name" else name, accent = overdue) {
                    if (a.str("waiting_since").isNotBlank())
                        Text("Waiting ${ago(a.str("waiting_since"))}${if (overdue) " · overdue" else ""}",
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (overdue) Danger else ClayDark)
                    Text(a.str("question"), fontSize = 14.sp, color = Ink)
                    if (a.str("kind") != "promise_due") {
                        OutlinedTextField(reply, { reply = it }, label = { Text("Suggested reply") }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton("Send in WhatsApp", Modifier.weight(1f)) {
                                openWhatsApp(ctx, client.str("phone"), reply)
                                act(a, "handled", then = {
                                    api.insert("interactions", JSONObject().put("salesperson_id", uid)
                                        .put("client_id", a.str("client_id")).put("kind", "wa_reply").put("direction", "out")
                                        .put("phone", client.str("phone").ifBlank { null } ?: JSONObject.NULL)
                                        .put("body", reply).put("occurred_at", Instant.now().toString()).put("status", "done"))
                                })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (client.str("phone").isNotBlank()) SecondaryButton("Call") {
                                ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${client.str("phone")}")))
                                act(a, "handled")
                            }
                            SecondaryButton("Handled") { act(a, "handled") }
                            SecondaryButton("Snooze 15m") {
                                act(a, "snoozed", extra = { put("snoozed_until", Instant.now().plusSeconds(900).toString()) })
                            }
                        }
                        Text("Not a client (family, friend, personal)", fontSize = 13.sp, color = Quiet,
                            modifier = Modifier.clickable { blocking = a }.padding(vertical = 6.dp))
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton("Open client") { nav.go(Screen.Client(a.str("client_id"))) }
                            SecondaryButton("Done") { act(a, "handled") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

fun openWhatsApp(ctx: android.content.Context, phone: String, text: String) {
    val intent = if (phone.length >= 10) {
        Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/91${phone.takeLast(10)}?text=${Uri.encode(text)}"))
    } else {
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage("com.whatsapp")
    }
    try { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text), "Send reply").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

// ------------------------------------------------------------------ Client picker (voice notes, chat import)
@Composable
fun ClientPicker(api: Api, initial: String, selected: JSONObject?, onSelect: (JSONObject?) -> Unit,
                 typedPhone: (String) -> Unit) {
    val uid = api.userId ?: ""
    var query by remember { mutableStateOf(initial) }
    val clients by load(Unit) {
        api.get("clients?select=id,name,phone&owner_id=eq.$uid&order=last_contact_at.desc.nullslast&limit=200").objects()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(query, { query = it; onSelect(null); typedPhone(it) },
            label = { Text("Client name or phone") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (selected != null) {
            Text("Selected: ${selected.str("name").ifBlank { selected.str("phone") }}", color = Good, fontSize = 13.sp)
        } else {
            val q = query.trim().lowercase()
            clients?.getOrNull().orEmpty()
                .filter { q.isEmpty() || it.str("name").lowercase().contains(q) || it.str("phone").contains(q) }
                .take(5)
                .forEach { c ->
                    Text("${c.str("name").ifBlank { "No name" }} · ${c.str("phone")}", fontSize = 14.sp, color = Ink,
                        modifier = Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(10.dp))
                            .clickable { onSelect(c); query = c.str("name").ifBlank { c.str("phone") } }.padding(12.dp))
                }
        }
    }
}

// ------------------------------------------------------------------ WhatsApp call voice note
@Composable
fun VoiceScreen(api: Api, nav: Nav, requestMic: (() -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val recorder = remember { VoiceRecorder(ctx) }
    var recording by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(recording) { while (recording) { delay(1000); seconds++; if (seconds >= 120) { recorder.stop(); recording = false } } }

    Column(pageModifier) {
        Header("WhatsApp call note", onBack = { if (recording) recorder.stop(); nav.back() })
        Column(Modifier.weight(1f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Who did you speak to?", fontWeight = FontWeight.SemiBold, color = Quiet, fontSize = 13.sp)
            ClientPicker(api, "", selected, { selected = it }, { typed = it })
            Spacer(Modifier.height(8.dp))
            Text("Speak in Hindi or English: what they need, the area, the look they like, and what you promised.",
                fontSize = 15.sp, color = Ink)
            Text("%d:%02d".format(seconds / 60, seconds % 60), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink,
                modifier = Modifier.align(Alignment.CenterHorizontally))
            Box(Modifier.align(Alignment.CenterHorizontally).size(96.dp)
                .background(if (recording) Danger else Clay, RoundedCornerShape(48.dp))
                .clickable {
                    if (recording) { recorder.stop(); recording = false }
                    else requestMic { try { seconds = 0; recorder.start(); recording = true } catch (e: Exception) { error = "Mic not available" } }
                }, contentAlignment = Alignment.Center) {
                Text(if (recording) "Stop" else "Record", color = Color.White, fontWeight = FontWeight.Bold)
            }
            if (error != null) Text(error!!, color = Danger, fontSize = 13.sp)
        }
        PrimaryButton(if (busy) "Uploading…" else "Done · create call card", Modifier.fillMaxWidth().padding(16.dp),
            enabled = !busy && !recording && recorder.file != null && (selected != null || Phone.normalize(typed) != null),
            dark = true) {
            val file = recorder.file ?: return@PrimaryButton
            busy = true
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        val uid = api.userId!!
                        val path = "$uid/${java.util.UUID.randomUUID()}.m4a"
                        api.upload(path, file.readBytes(), "audio/mp4")
                        api.insert("interactions", JSONObject().put("salesperson_id", uid).put("kind", "voice_note")
                            .put("direction", "out").put("client_id", selected?.str("id") ?: JSONObject.NULL)
                            .put("phone", selected?.str("phone")?.ifBlank { null } ?: Phone.normalize(typed) ?: JSONObject.NULL)
                            .put("audio_path", path).put("duration_sec", seconds)
                            .put("occurred_at", Instant.now().toString()).put("status", "uploaded"))
                        file.delete()
                    }
                }
                busy = false
                r.onSuccess { nav.back() }.onFailure { error = it.message }
            }
        }
    }
}

// ------------------------------------------------------------------ WhatsApp chat import
@Composable
fun ImportScreen(api: Api, text: String, title: String, nav: Nav) {
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val guess = title.substringAfter("WhatsApp Chat with ", "").removeSuffix(".txt").trim()
    Column(pageModifier) {
        Header("Import WhatsApp chat", "${text.lines().size} lines", onBack = nav.back)
        Column(Modifier.weight(1f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Which client is this chat with?", fontWeight = FontWeight.SemiBold, color = Quiet, fontSize = 13.sp)
            ClientPicker(api, guess, selected, { selected = it }, { typed = it })
            Text(text.take(600), fontSize = 12.sp, color = Quiet)
            if (error != null) Text(error!!, color = Danger, fontSize = 13.sp)
        }
        PrimaryButton(if (busy) "Importing…" else "Import and analyse", Modifier.fillMaxWidth().padding(16.dp),
            enabled = !busy && (selected != null || Phone.normalize(typed) != null)) {
            busy = true
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        api.insert("interactions", JSONObject().put("salesperson_id", api.userId!!).put("kind", "wa_export")
                            .put("direction", "in").put("client_id", selected?.str("id") ?: JSONObject.NULL)
                            .put("phone", selected?.str("phone")?.ifBlank { null } ?: Phone.normalize(typed) ?: JSONObject.NULL)
                            .put("contact_name", guess.ifBlank { null } ?: JSONObject.NULL)
                            .put("body", text.takeLast(200_000)).put("occurred_at", Instant.now().toString()).put("status", "new"))
                    }
                }
                busy = false
                r.onSuccess { nav.back() }.onFailure { error = it.message }
            }
        }
    }
}
