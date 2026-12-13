package com.urbanclay.sales

import androidx.compose.foundation.background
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

// Colours from the UrbanClay design
val Ground = Color(0xFFF7F4F0)
val Ink = Color(0xFF1C1917)
val Quiet = Color(0xFF57534E)
val Clay = Color(0xFFB4532A)
val ClayDark = Color(0xFF9A3F1C)
val ClayTint = Color(0xFFFBEDE6)
val Line = Color(0xFFE7E2DC)
val Chip = Color(0xFFF2EEE9)
val Good = Color(0xFF15803D)
val Danger = Color(0xFFB91C1C)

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
    val shape = RoundedCornerShape(16.dp)
    var m = Modifier.fillMaxWidth().background(Color.White, shape)
    if (accent) m = m.border(1.5.dp, Clay, shape)
    Column(m.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            color = if (accent) ClayDark else Quiet, letterSpacing = 0.7.sp)
        content()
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
    Button(onClick = onClick, enabled = enabled, modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(26.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (dark) Ink else Clay, contentColor = Color.White)) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier.height(48.dp), shape = RoundedCornerShape(24.dp)) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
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
