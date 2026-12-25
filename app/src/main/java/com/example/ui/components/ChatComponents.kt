package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AvatarColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
fun ContactAvatar(
    name: String,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val initials = remember(name) { buildInitials(name) }
    val bgColor = remember(name) {
        val idx = abs(name.trim().lowercase().hashCode()) % AvatarColors.size
        AvatarColors[idx]
    }
    val fontSize = remember(size) { (size.value * 0.37f).sp }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            color = Color.White,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun AppSourceBadge(
    isBusiness: Boolean,
    label: String,
    modifier: Modifier = Modifier
) {
    val containerColor = if (isBusiness) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (isBusiness) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = containerColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 10.sp,
                lineHeight = 12.sp
            ),
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun buildInitials(name: String): String {
    val parts = name.trim()
        .split(Regex("\\s+"))
        .map { it.filter { ch -> ch.isLetterOrDigit() } }
        .filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2).uppercase(Locale.ROOT)
        else -> "${parts[0].first()}${parts[1].first()}".uppercase(Locale.ROOT)
    }
}

fun formatChatListTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (timestampMs <= 0L) return ""
    val locale = Locale.forLanguageTag("id-ID")
    val targetCal = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
    return when {
        isSameDay(targetCal, nowCal) ->
            SimpleDateFormat("HH:mm", locale).format(Date(timestampMs))
        isYesterday(targetCal, nowCal) -> "Kemarin"
        else ->
            SimpleDateFormat("dd MMM", locale).format(Date(timestampMs))
    }
}

fun formatBubbleTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return SimpleDateFormat("HH:mm", Locale.forLanguageTag("id-ID")).format(Date(timestampMs))
}

fun formatDateSeparator(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val locale = Locale.forLanguageTag("id-ID")
    val targetCal = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
    return when {
        isSameDay(targetCal, nowCal) -> "Hari ini"
        isYesterday(targetCal, nowCal) -> "Kemarin"
        else -> SimpleDateFormat("d MMMM yyyy", locale).format(Date(timestampMs))
    }
}

fun isSameCalendarDay(firstMs: Long, secondMs: Long): Boolean {
    val c1 = Calendar.getInstance().apply { timeInMillis = firstMs }
    val c2 = Calendar.getInstance().apply { timeInMillis = secondMs }
    return isSameDay(c1, c2)
}

private fun isSameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

private fun isYesterday(target: Calendar, now: Calendar): Boolean {
    val yesterday = (now.clone() as Calendar).apply {
        add(Calendar.DAY_OF_YEAR, -1)
    }
    return isSameDay(target, yesterday)
}
