package com.urbanclay.sales

import androidx.compose.foundation.background
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Colours: iOS-style greys with UrbanClay clay as the only action colour
val Ground = Color(0xFFF2F2F7)
val Ink = Color(0xFF1C1C1E)
val Quiet = Color(0xFF6E6E73)
val Clay = Color(0xFFB4532A)
val ClayDark = Color(0xFF8F3F1E)
val ClayTint = Color(0xFFFBEDE6)
val Line = Color(0xFFE5E5EA)
val Chip = Color(0xFFF2F2F7)
val Good = Color(0xFF1E7D3A)
val Danger = Color(0xFFC4321F)
val Amber = Color(0xFFE8890C)
val Chevron = Color(0xFFC7C7CC)

@Composable
fun UrbanClayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(primary = Clay, onPrimary = Color.White, background = Ground,
            surface = Color.White, onSurface = Ink, secondary = ClayDark),
        content = content,
    )
}

/** Loads data off the main thread; reloads when [key] changes. null = still loading. */
@Composable
fun <T> load(key: Any?, block: () -> T): State<Result<T>?> =
    produceState<Result<T>?>(initialValue = null, key) {
        value = withContext(Dispatchers.IO) { runCatching(block) }
    }

@Composable
fun Header(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null,
           trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(44.dp).background(Color.White, CircleShape)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Ink)
            }
            Spacer(Modifier.size(12.dp))
        } else Spacer(Modifier.size(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = Quiet)
        }
        trailing()
    }
}

@Composable
fun Section(title: String, accent: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = if (accent) Clay else Quiet, letterSpacing = 0.3.sp)
        content()
    }
}

// ---------- iOS-style building blocks ----------

/** Big page title, with an optional small grey line above it. */
@Composable
fun LargeTitle(title: String, overline: String? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            if (overline != null) Text(overline, fontSize = 13.sp, color = Quiet, fontWeight = FontWeight.Medium)
            Text(title, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Ink, letterSpacing = (-0.5).sp)
        }
        trailing()
    }
}

/** "‹ Today" back link at the top left. */
@Composable
fun BackLink(label: String, onClick: () -> Unit) {
    Row(Modifier.padding(start = 8.dp, top = 8.dp).height(44.dp).clickable(onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("‹", fontSize = 28.sp, color = Clay, modifier = Modifier.padding(end = 4.dp))
        Text(label, fontSize = 17.sp, color = Clay)
    }
}

/** Small grey caps label above a group. */
@Composable
fun GroupLabel(text: String, color: Color = Quiet) {
    Text(text.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color, letterSpacing = 0.3.sp,
        modifier = Modifier.padding(start = 36.dp, end = 20.dp, top = 22.dp, bottom = 6.dp))
}

/** White rounded group of rows (inset grouped list). Rows are separated by thin lines. */
@Composable
fun Group(rows: List<@Composable () -> Unit>) {
    if (rows.isEmpty()) return
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(Color.White, RoundedCornerShape(14.dp))) {
        rows.forEachIndexed { i, row ->
            row()
            if (i < rows.lastIndex) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(Line))
        }
    }
}

/** One row: optional coloured dot, title, grey subtitle, right text or small button, chevron. */
@Composable
fun ListRow(title: String, subtitle: String? = null, dot: Color? = null, value: String? = null,
            valueColor: Color = Quiet, action: String? = null, onAction: (() -> Unit)? = null,
            chevron: Boolean = false, titleColor: Color = Ink, onClick: (() -> Unit)? = null) {
    var m = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Row(m.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (dot != null) Box(Modifier.size(10.dp).background(dot, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = if (subtitle != null) FontWeight.SemiBold else FontWeight.Normal,
                color = titleColor, maxLines = 1)
            if (subtitle != null) Text(subtitle, fontSize = 14.sp, color = Quiet, maxLines = 2, lineHeight = 19.sp)
        }
        if (value != null) Text(value, fontSize = 15.sp, color = valueColor, maxLines = 1,
            fontWeight = if (valueColor != Quiet) FontWeight.SemiBold else FontWeight.Normal)
        if (action != null && onAction != null) PillButton(action, onAction)
        if (chevron) Text("›", fontSize = 22.sp, color = Chevron)
    }
}

/** Small tinted rounded button, e.g. "Reply". */
@Composable
fun PillButton(text: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 36.dp).background(ClayTint, RoundedCornerShape(18.dp)).clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Clay)
    }
}

/** The one big action on a screen. */
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.fillMaxWidth().height(50.dp).background(Clay, RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

/** Round white button with a label under it (Call, WhatsApp, Note). */
@Composable
fun RoundAction(label: String, symbol: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.clickable(onClick = onClick)) {
        Box(Modifier.size(52.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
            Text(symbol, fontSize = 22.sp, color = Clay)
        }
        Text(label, fontSize = 12.sp, color = Clay, fontWeight = FontWeight.Medium)
    }
}

/** Bottom tab bar: Today, Clients, Settings. */
@Composable
fun TabBar(selected: Int, onSelect: (Int) -> Unit) {
    val tabs = listOf("⌂" to "Today", "◉" to "Clients", "⚙" to "Settings")
    Column(Modifier.fillMaxWidth().background(Color(0xFFF9F9F9))) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFD8D8DC)))
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceAround) {
            tabs.forEachIndexed { i, (icon, label) ->
                val c = if (i == selected) Clay else Quiet
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(88.dp).clickable { onSelect(i) }.padding(vertical = 2.dp)) {
                    Text(icon, fontSize = 22.sp, color = c)
                    Text(label, fontSize = 11.sp, color = c, fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

/** Expandable row: tap to show the content below it. */
@Composable
fun ExpandRow(title: String, value: String?, valueColor: Color = Quiet, startOpen: Boolean = false,
              content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(startOpen) }
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open = !open }.padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontSize = 17.sp, color = Ink, modifier = Modifier.weight(1f))
            if (value != null) Text(value, fontSize = 15.sp, color = valueColor, maxLines = 1,
                fontWeight = if (valueColor != Quiet) FontWeight.SemiBold else FontWeight.Normal)
            Text(if (open) "⌄" else "›", fontSize = 22.sp, color = Chevron)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun HeatPill(heat: String, score: Int?) {
    val (bg, fg) = when (heat) {
        "hot" -> ClayTint to ClayDark
        "warm" -> Color(0xFFFEF3C7) to Color(0xFF854D0E)
        else -> Color(0xFFDBEAFE) to Color(0xFF1E40AF)
    }
    val label = heat.replaceFirstChar { it.uppercase() } + (if (score != null) " · $score" else "")
    Box(Modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

@Composable
fun Tag(text: String) {
    Box(Modifier.background(Chip, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp)) {
        Text(text, fontSize = 12.sp, color = Ink)
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, dark: Boolean = false,
                  onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.height(50.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (dark) Ink else Clay, contentColor = Color.White)) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 44.dp).background(ClayTint, RoundedCornerShape(12.dp)).clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Clay)
    }
}

@Composable
fun ErrorText(e: Throwable?) {
    if (e != null) Text(e.message ?: "Something went wrong", color = Danger, fontSize = 13.sp,
        modifier = Modifier.padding(16.dp))
}

// ---------- time helpers ----------
fun parseInstant(iso: String): Instant? = try { Instant.parse(iso) } catch (_: Exception) {
    try { java.time.OffsetDateTime.parse(iso).toInstant() } catch (_: Exception) { null }
}

fun ago(iso: String): String {
    val t = parseInstant(iso) ?: return ""
    val m = Duration.between(t, Instant.now()).toMinutes()
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min"
        m < 24 * 60 -> "${m / 60} h ${m % 60} min"
        else -> "${m / (24 * 60)} days"
    }
}

fun shortDate(iso: String): String {
    if (iso.isBlank()) return ""
    return try {
        val d = if (iso.length == 10) LocalDate.parse(iso)
        else parseInstant(iso)?.atZone(ZoneId.systemDefault())?.toLocalDate() ?: return iso
        d.format(DateTimeFormatter.ofPattern("EEE d MMM"))
    } catch (_: Exception) { iso }
}

fun todayStartIso(): String =
    LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toString()

val STAGES = listOf("Enquiry", "Product selection", "Rates", "Samples", "Site visit", "Quote",
    "Negotiation", "Terms and conditions", "Won", "Lost")
