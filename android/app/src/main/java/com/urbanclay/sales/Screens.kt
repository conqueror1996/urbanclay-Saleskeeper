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

// ------------------------------------------------------------------ Home
@Composable
fun HomeScreen(api: Api, nav: Nav) {
    val ctx = LocalContext.current
    val uid = api.userId ?: ""
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); tick++ } }
    var adding by remember { mutableStateOf(false) }
    val data by load(tick) {
        runCatching { Privacy.refresh(ctx, api) }
        if (api.get("team?select=id&id=eq.$uid").length() == 0) throw NotOnTeam()
        val today = Api.enc(todayStartIso())
        val calls = api.get("interactions?select=id&kind=eq.call&salesperson_id=eq.$uid&occurred_at=gte.$today").length()
        val hot = api.get("clients?select=id&heat=eq.hot&owner_id=eq.$uid").length()
        val due = api.get("promises?select=id,clients!inner(owner_id)&done=eq.false&by_party=eq.us" +
            "&due_date=lte.${LocalDate.now()}&clients.owner_id=eq.$uid").length()
        val waiting = api.get("alerts?select=*,clients(name,phone)&status=eq.open&salesperson_id=eq.$uid" +
            "&kind=in.(waiting_reply,overdue)&order=waiting_since.asc").objects()
        val busy = api.get("interactions?select=id&salesperson_id=eq.$uid&status=in.(new,uploaded,processing)" +
            "&kind=in.(call,voice_note,wa_export)").length()
        val cards = api.get("call_cards?select=*,clients(name,phone)&salesperson_id=eq.$uid" +
            "&order=created_at.desc&limit=30").objects()
        listOf(calls, hot, due, waiting, busy, cards)
    }

    Column(pageModifier) {
        if (adding) AddClientDialog(api, onDone = { adding = false; tick++ })
        Header("UrbanClay Sales", api.email) {
            IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Add client", tint = Ink) }
            IconButton(onClick = { Jobs.syncNow(ctx); tick++ }) { Icon(Icons.Filled.Refresh, "Sync now", tint = Ink) }
            IconButton(onClick = { nav.go(Screen.Setup) }) { Icon(Icons.Filled.Settings, "Setup", tint = Ink) }
        }
        val r = data
        if (r == null) { Loading(); return@Column }
        if (r.exceptionOrNull() is NotOnTeam) {
            Section("Not linked to the team yet", accent = true) {
                Text("You're signed in as ${api.email ?: ""}, but this login isn't on the UrbanClay sales team, " +
                    "so calls and messages can't be saved yet. Ask your manager to add your email to the team list. " +
                    "This screen updates by itself once you're added.", fontSize = 14.sp, color = Ink, lineHeight = 20.sp)
            }
            return@Column
        }
        r.exceptionOrNull()?.let { ErrorText(it); return@Column }
        val v = r.getOrThrow()
        @Suppress("UNCHECKED_CAST") val waiting = v[3] as List<JSONObject>
        @Suppress("UNCHECKED_CAST") val cards = v[5] as List<JSONObject>

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("${v[0]}", "Calls today", Modifier.weight(1f))
                Stat("${v[1]}", "Hot leads", Modifier.weight(1f), hot = true)
                Stat("${v[2]}", "Promises due", Modifier.weight(1f))
            }
            if (waiting.isNotEmpty()) {
                val oldest = waiting.first()
                Column(Modifier.fillMaxWidth().background(Clay, RoundedCornerShape(14.dp))
                    .clickable { nav.go(Screen.Waiting) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text("${waiting.size} client${if (waiting.size > 1) "s" else ""} waiting for reply ›",
                        color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("Oldest: ${oldest.obj("clients").str("name").ifBlank { oldest.obj("clients").str("phone") }}, " +
                        ago(oldest.str("waiting_since")), color = ClayTint, fontSize = 12.sp)
                }
            }
            if ((v[4] as Int) > 0) Text("${v[4]} conversation(s) being analysed by the office AI…", fontSize = 13.sp, color = Quiet)
            Text("Recent calls", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Ink,
                modifier = Modifier.padding(top = 6.dp))
            if (cards.isEmpty()) Text("No call cards yet. After your next recorded call, its card appears here.",
                fontSize = 14.sp, color = Quiet)
            for (c in cards) CallRow(c) { nav.go(Screen.Card(c.str("id"))) }
            Spacer(Modifier.height(12.dp))
        }
        PrimaryButton("Add WhatsApp call note", Modifier.fillMaxWidth().padding(16.dp), dark = true) {
            nav.go(Screen.Voice)
        }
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
private fun Stat(value: String, label: String, modifier: Modifier, hot: Boolean = false) {
    Column(modifier.background(if (hot) ClayTint else Color.White, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (hot) ClayDark else Ink)
        Text(label, fontSize = 12.sp, color = if (hot) ClayDark else Quiet)
    }
}

@Composable
private fun CallRow(c: JSONObject, onClick: () -> Unit) {
    val card = c.obj("card")
    val client = c.obj("clients")
    val needsReview = !c.optBoolean("confirmed")
    val shape = RoundedCornerShape(16.dp)
    var m = Modifier.fillMaxWidth().background(Color.White, shape)
    if (needsReview && c.str("heat") == "hot") m = m.border(1.5.dp, Clay, shape)
    Column(m.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(client.str("name").ifBlank { client.str("phone").ifBlank { "Unknown" } }, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
            HeatPill(c.str("heat"), c.optInt("score"))
        }
        val pm = card.obj("product_match")
        Text(listOf(card.obj("site").str("area_sqft").let { if (it.isNotBlank()) "~${it.substringBefore('.')} sq ft" else "" },
            pm.str("series")).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { c.str("summary").take(80) },
            fontSize = 13.sp, color = Quiet)
        Row {
            Text(c.str("next_action"), fontSize = 12.sp, color = Ink, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f))
            Text(if (needsReview) "Review ›" else "Saved ✓", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = if (needsReview) ClayDark else Good)
        }
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Clay)
    }
}

// ------------------------------------------------------------------ Call card
@Composable
fun CardScreen(api: Api, id: String, nav: Nav) {
    var tick by remember { mutableIntStateOf(0) }
    val data by load(tick) {
        api.get("call_cards?select=*,clients(name,phone,stage,client_type,city)&id=eq.$id").objects().firstOrNull()
    }
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val row = data?.getOrNull()

    Column(pageModifier) {
        val client = row?.obj("clients") ?: JSONObject()
        Header(client.str("name").ifBlank { client.str("phone").ifBlank { "Call card" } },
            listOf(client.str("client_type"), client.str("city"), row?.str("created_at")?.let { shortDate(it) } ?: "")
                .filter { it.isNotBlank() }.joinToString(" · "), onBack = nav.back) {
            if (row != null) HeatPill(row.str("heat"), row.optInt("score"))
        }
        if (data == null) { Loading(); return@Column }
        if (row == null) { ErrorText(data?.exceptionOrNull() ?: Exception("Card not found")); return@Column }
        val card = row.obj("card")

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Section("Summary") {
                Text(row.str("summary"), fontSize = 14.sp, color = Ink, lineHeight = 20.sp)
                val com = card.obj("commercial")
                val tags = listOfNotNull(
                    com.str("budget").takeIf { it.isNotBlank() }?.let { "Budget $it" },
                    com.str("timeline").takeIf { it.isNotBlank() },
                    if (com.optBoolean("decision_maker")) "Decision-maker" else null,
                    card.obj("site").str("area_sqft").takeIf { it.isNotBlank() }?.let { "~${it.substringBefore('.')} sq ft" },
                )
                FlowTags(tags)
                Text("Full sales note & history ›", color = ClayDark, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                    modifier = Modifier.clickable { nav.go(Screen.Client(row.str("client_id"))) })
            }
            val pm = card.obj("product_match")
            Section("Best product", accent = true) {
                Text(pm.str("series").ifBlank { pm.str("category") }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                if (pm.str("finish").isNotBlank()) Text("Finish: ${pm.str("finish")}", fontSize = 13.sp, color = Quiet)
                if (pm.str("reason").isNotBlank()) Text(pm.str("reason"), fontSize = 13.sp, color = Ink)
                if (pm.str("alternative").isNotBlank()) Text("Also consider: ${pm.str("alternative")}", fontSize = 12.sp, color = Quiet)
            }
            Section("Quote suggestion") { Text(quoteText(card.obj("quote")), fontSize = 15.sp, color = Ink) }
            val nba = card.obj("next_best_action")
            Section("Next best action", accent = true) {
                val ctx = LocalContext.current
                val ns = card.obj("next_step")
                val action = nba.str("action").ifBlank { row.str("next_action").ifBlank { ns.str("action") } }
                val whenIso = nba.str("when").ifBlank { ns.str("due") }
                Text(action + (whenIso.takeIf { it.isNotBlank() }?.let { " · ${shortDate(it)}" } ?: ""),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                if (nba.str("why").isNotBlank()) Text("Why: ${nba.str("why")}", fontSize = 13.sp, color = Quiet)
                if (nba.str("say_this").isNotBlank()) {
                    Column(Modifier.fillMaxWidth().background(Ground, RoundedCornerShape(12.dp)).padding(12.dp)) {
                        Text("SAY THIS", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ClayDark)
                        Text(nba.str("say_this"), fontSize = 14.sp, color = Ink, lineHeight = 20.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (client.str("phone").isNotBlank()) SecondaryButton("Call") {
                            ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${client.str("phone")}")))
                        }
                        SecondaryButton("Send on WhatsApp") { openWhatsApp(ctx, client.str("phone"), nba.str("say_this")) }
                    }
                }
                val nd = card.obj("next_decision")
                if (nd.str("what").isNotBlank()) Text("Client decides: ${nd.str("what")}" +
                    (nd.str("by_when").takeIf { it.isNotBlank() }?.let { " (by ${shortDate(it)})" } ?: ""),
                    fontSize = 13.sp, color = Quiet)
                Text("Stage: ${client.str("stage")} → ${row.str("suggested_stage")}", fontSize = 13.sp, color = ClayDark)
            }
            val plan = card.optJSONArray("close_plan")
            if (plan != null && plan.length() > 0) Section("Path to the order") {
                if (card.has("win_probability") && !card.isNull("win_probability"))
                    Text("Win chance: ${card.optInt("win_probability")}%", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = if (card.optInt("win_probability") >= 60) Good else ClayDark)
                (0 until plan.length()).forEach { Text("${it + 1}. ${plan.getString(it)}", fontSize = 13.sp, color = Ink) }
            }
            ListSection("Risks to this deal", card.optJSONArray("deal_risks")?.let { a -> (0 until a.length()).map { a.getString(it) } })
            ListSection("Promises", card.optJSONArray("promises")?.objects()?.map {
                "${if (it.str("by") == "us") "We" else "Client"}: ${it.str("what")}" +
                    (it.str("due").takeIf { d -> d.isNotBlank() }?.let { d -> " · ${shortDate(d)}" } ?: "")
            })
            ListSection("Objections", card.optJSONArray("objections")?.objects()?.map { "${it.str("type")}: ${it.str("detail")}" })
            ListSection("Ask on the next call", card.optJSONArray("ask_next_call")?.let { a -> (0 until a.length()).map { a.getString(it) } })
            Spacer(Modifier.height(8.dp))
        }
        if (!row.optBoolean("confirmed")) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SecondaryButton("Edit") { editing = true }
                PrimaryButton(if (busy) "Saving…" else "Confirm & save", Modifier.weight(1f), enabled = !busy) {
                    busy = true
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            runCatching { api.update("call_cards", "id=eq.$id", JSONObject()
                                .put("confirmed", true).put("confirmed_at", Instant.now().toString())) }
                        }
                        busy = false
                        nav.back()
                    }
                }
            }
        } else {
            Text("Saved. Zoho is updated by the office AI.", color = Good, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        }
    }

    if (editing && row != null) {
        EditCardDialog(row.str("suggested_stage"), row.str("next_action"), onDismiss = { editing = false }) { stage, action ->
            editing = false
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { api.update("call_cards", "id=eq.$id",
                        JSONObject().put("suggested_stage", stage).put("next_action", action)) }
                }
                tick++
            }
        }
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

// ------------------------------------------------------------------ Client file
@Suppress("UNCHECKED_CAST")
@Composable
fun ClientScreen(api: Api, id: String, nav: Nav) {
    var tick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val data by load(tick) {
        val client = api.get("clients?id=eq.$id").objects().firstOrNull() ?: JSONObject()
        val req = api.get("requirements?client_id=eq.$id").objects().firstOrNull() ?: JSONObject()
        val promises = api.get("promises?client_id=eq.$id&order=created_at.desc").objects()
        val cards = api.get("call_cards?select=id,summary,created_at,suggested_stage&client_id=eq.$id&order=created_at.desc").objects()
        val msgs = api.get("interactions?select=kind,body,occurred_at,direction&client_id=eq.$id" +
            "&kind=in.(wa_message,wa_reply)&order=occurred_at.desc&limit=15").objects()
        listOf(client, req, promises, cards, msgs)
    }
    val v = data?.getOrNull()
    var blocking by remember { mutableStateOf(false) }
    if (blocking) {
        val c = (v?.get(0) as JSONObject?) ?: JSONObject()
        NotClientDialog(api, id, c.str("phone"), c.str("name"), onDismiss = { blocking = false },
            onDone = { blocking = false; nav.back() })
    }
    Column(pageModifier) {
        val client = (v?.get(0) as JSONObject?) ?: JSONObject()
        Header(client.str("name").ifBlank { client.str("phone").ifBlank { "Client" } },
            listOf(client.str("client_type"), client.str("city"), client.str("phone")).filter { it.isNotBlank() }.joinToString(" · "),
            onBack = nav.back) { if (client.str("stage").isNotBlank()) Tag(client.str("stage")) }
        if (data == null) { Loading(); return@Column }
        if (v == null) { ErrorText(data?.exceptionOrNull()); return@Column }
        val req = v[1] as JSONObject
        val profile = req.obj("profile")
        val promises = v[2] as List<JSONObject>
        val cards = v[3] as List<JSONObject>
        val msgs = v[4] as List<JSONObject>

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ClientBrief(profile.obj("brief"), client.str("phone"))
            val nd = profile.obj("next_decision")
            if (nd.str("what").isNotBlank()) {
                Column(Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(16.dp)).padding(16.dp)) {
                    Text("NEXT DECISION", fontSize = 12.sp, color = Color(0xFFE7C3B0), fontWeight = FontWeight.SemiBold)
                    Text(nd.str("what"), fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                    if (nd.str("by_when").isNotBlank()) Text("Expected by ${shortDate(nd.str("by_when"))}", fontSize = 12.sp, color = Color(0xFFD6D3D1))
                }
            }
            Section("Requirement") {
                val rows = listOf(
                    "Project" to listOf(profile.obj("project").str("building_type"), profile.obj("project").optJSONArray("surfaces")?.join(", ")?.replace("\"", "") ?: "").filter { it.isNotBlank() }.joinToString(", "),
                    "Area" to profile.obj("site").str("area_sqft").let { if (it.isNotBlank()) "~${it.substringBefore('.')} sq ft" else "" },
                    "Look" to profile.obj("design_intent").str("look"),
                    "Budget" to profile.obj("commercial").str("budget"),
                    "Timeline" to profile.obj("commercial").str("timeline"),
                    "Wall" to profile.obj("site").str("wall_condition"),
                    "Product" to listOf(profile.obj("product_match").str("series"), profile.obj("product_match").str("finish")).filter { it.isNotBlank() }.joinToString(" · "),
                )
                rows.forEach { (k, value) ->
                    Row { Text(k, fontSize = 13.sp, color = Quiet, modifier = Modifier.size(width = 80.dp, height = 20.dp))
                        Text(value.ifBlank { "Unknown" }, fontSize = 13.sp, color = if (value.isBlank()) ClayDark else Ink) }
                }
            }
            val ask = req.optJSONArray("ask_next")
            if (profile.obj("brief").length() == 0 && ask != null && ask.length() > 0) Section("Ask on the next call", accent = true) {
                (0 until ask.length()).forEach { Text("• ${ask.getString(it)}", fontSize = 13.sp, color = Ink) }
            }
            if (promises.isNotEmpty()) Section("Promises") {
                promises.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = p.optBoolean("done"), onCheckedChange = { done ->
                            scope.launch {
                                withContext(Dispatchers.IO) { runCatching { api.update("promises", "id=eq.${p.str("id")}", JSONObject().put("done", done)) } }
                                tick++
                            }
                        })
                        Text("${if (p.str("by_party") == "us") "We" else "Client"}: ${p.str("what")}" +
                            (p.str("due_date").takeIf { it.isNotBlank() }?.let { " · ${shortDate(it)}" } ?: ""),
                            fontSize = 13.sp, color = Ink)
                    }
                }
            }
            Section("History") {
                if (cards.isEmpty() && msgs.isEmpty()) Text("No history yet", fontSize = 13.sp, color = Quiet)
                cards.forEach { c ->
                    Column(Modifier.fillMaxWidth().clickable { nav.go(Screen.Card(c.str("id"))) }.padding(vertical = 4.dp)) {
                        Text("${shortDate(c.str("created_at"))} · Call · ${c.str("suggested_stage")}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Text(c.str("summary"), fontSize = 13.sp, color = Quiet)
                    }
                }
                msgs.forEach { m ->
                    Text("${shortDate(m.str("occurred_at"))} · ${if (m.str("direction") == "out") "You" else "Client"} (WhatsApp): ${m.str("body").take(140)}",
                        fontSize = 13.sp, color = Ink, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
            Text("Not a client? Stop capturing and delete their messages", fontSize = 13.sp, color = Quiet,
                modifier = Modifier.clickable { blocking = true }.padding(vertical = 8.dp))
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ------------------------------------------------------------------ Client brief
// What the client wants, every question they asked (answered or not, with the right answer),
// what we still need to ask, which products fit, and the message to send next.
@Composable
private fun ClientBrief(brief: JSONObject, phone: String) {
    if (brief.length() == 0) return
    val ctx = LocalContext.current
    val wants = brief.str("client_wants")
    if (wants.isNotBlank()) {
        Column(Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(16.dp)).padding(16.dp)) {
            Text("WHAT THEY WANT", fontSize = 12.sp, color = Color(0xFFE7C3B0), fontWeight = FontWeight.SemiBold)
            Text(wants, fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp)
        }
    }
    val asked = brief.optJSONArray("asked")
    if (asked != null && asked.length() > 0) {
        val items = (0 until asked.length()).map { asked.getJSONObject(it) }
        val open = items.count { !it.optBoolean("answered") }
        Section(if (open > 0) "What they asked · $open not answered" else "What they asked · all answered", accent = open > 0) {
            items.sortedBy { it.optBoolean("answered") }.forEach { a ->
                val done = a.optBoolean("answered")
                Row(verticalAlignment = Alignment.Top) {
                    Text(if (done) "✓" else "?", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        color = if (done) Good else ClayDark, modifier = Modifier.width(22.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.str("q"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        if (a.str("answer").isNotBlank())
                            Text("Answer: ${a.str("answer")}", fontSize = 13.sp, color = Quiet, lineHeight = 18.sp)
                        Text("${a.str("source").ifBlank { "Conversation" }} · ${shortDate(a.str("last_asked"))}",
                            fontSize = 11.sp, color = Quiet)
                    }
                }
                if (!done && a.str("answer").isNotBlank() && phone.isNotBlank()) {
                    SecondaryButton("Send this answer on WhatsApp") { openWhatsApp(ctx, phone, a.str("answer")) }
                }
            }
        }
    }
    val toAsk = brief.optJSONArray("to_ask")
    if (toAsk != null && toAsk.length() > 0) Section("Still to ask") {
        (0 until toAsk.length()).forEach { Text("• ${toAsk.getString(it)}", fontSize = 13.sp, color = Ink, lineHeight = 18.sp) }
    }
    val pr = brief.obj("products")
    val plan = pr.optJSONArray("plan")
    if (plan != null && plan.length() > 0) Section("Product plan · where what goes") {
        (0 until plan.length()).map { plan.getJSONObject(it) }.forEach { p ->
            Column(Modifier.fillMaxWidth().background(Ground, RoundedCornerShape(12.dp)).padding(10.dp)) {
                Text(p.str("place").replaceFirstChar { it.uppercase() }, fontSize = 12.sp, color = ClayDark, fontWeight = FontWeight.SemiBold)
                Text(p.str("product") + (p.str("finish").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                if (p.str("why").isNotBlank()) Text(p.str("why"), fontSize = 13.sp, color = Quiet, lineHeight = 18.sp)
            }
        }
    }
    if (pr.str("recommended").isNotBlank() || (pr.optJSONArray("interested")?.length() ?: 0) > 0) Section("Products") {
        val interested = pr.optJSONArray("interested")
        if (interested != null && interested.length() > 0)
            Text("Interested in: " + (0 until interested.length()).joinToString(", ") { interested.getString(it) }, fontSize = 13.sp, color = Ink)
        if (pr.str("recommended").isNotBlank()) Text("Best fit: ${pr.str("recommended")}" +
            (pr.str("finish").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        if (pr.str("reason").isNotBlank()) Text(pr.str("reason"), fontSize = 13.sp, color = Quiet)
        if (pr.str("alternative").isNotBlank()) Text("Also consider: ${pr.str("alternative")}", fontSize = 13.sp, color = Quiet)
        if (pr.str("colours_liked").isNotBlank()) Text("Likes: ${pr.str("colours_liked")}", fontSize = 13.sp, color = Ink)
        if (pr.str("colours_disliked").isNotBlank()) Text("Dislikes: ${pr.str("colours_disliked")}", fontSize = 13.sp, color = Ink)
    }
    val c = brief.obj("connect")
    if (c.str("message").isNotBlank()) Section("Connect next", accent = true) {
        if (c.str("action").isNotBlank()) Text(c.str("action") + (c.str("when").takeIf { it.isNotBlank() }?.let { " · ${shortDate(it)}" } ?: ""),
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Column(Modifier.fillMaxWidth().background(Ground, RoundedCornerShape(12.dp)).padding(12.dp)) {
            Text("SAY THIS", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ClayDark)
            Text(c.str("message"), fontSize = 14.sp, color = Ink, lineHeight = 20.sp)
        }
        if (phone.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Call") { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) }
            SecondaryButton("Send on WhatsApp") { openWhatsApp(ctx, phone, c.str("message")) }
        }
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
