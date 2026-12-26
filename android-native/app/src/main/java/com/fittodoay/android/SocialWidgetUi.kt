package com.fittodoay.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val mint = Color(0xff53ecd1)
private val muted = Color(0xffb3c5da)
private val track = Color(0x20ffffff)
private val ru = Locale.forLanguageTag("ru")
private val shortDate = DateTimeFormatter.ofPattern("d MMM", ru)
private fun number(value: Double) = NumberFormat.getNumberInstance(ru).format(value)

@Composable internal fun WorkoutSummary(post: SocialFeedItem, widget: SocialWidget, link: Boolean) {
    Surface(color = Color(0xff101c2c), contentColor = Color.White) {
        Column(Modifier.fillMaxWidth().testTag("social-widget-${post.id}")
            .background(Brush.linearGradient(listOf(Color(0xff172e3b), Color(0xff14504f), Color(0xff101c2c))))
            .padding(15.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    if (post.programName.isNotBlank()) Text(post.programName.uppercase(ru), color = mint, style = MaterialTheme.typography.labelMedium)
                    Text(post.dayName.ifBlank { "Тренировка" }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    if (post.completion == 100) Text("План выполнен", color = muted, style = MaterialTheme.typography.bodySmall)
                    post.durationMinutes?.let { Text("$it мин", color = muted) }
                }
                post.completion?.let { percent ->
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(progress = { percent / 100f }, modifier = Modifier.size(72.dp),
                            color = mint, strokeWidth = 5.dp, trackColor = track)
                        Text("$percent%", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                post.exerciseCount?.let { Stat("$it", "упражнений") }
                Stat(widget.plannedSets?.let { "${widget.completedSets} / $it" } ?: "${widget.completedSets}", "подходов")
                if (post.showTonnage) Stat(number(post.tonnage), "тоннаж, кг")
                else widget.totalReps?.let { Stat("$it", "повторений") }
            }
            HorizontalDivider(color = track)
            val comparison = widget.comparison
            if (comparison != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (comparison.partial) "Нагрузка · общие упражнения" else "Нагрузка за тренировку",
                        Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    val delta = comparison.deltaPercent
                    Text((if (delta > 0) "+" else "") + number(delta) + "%", color = mint, fontWeight = FontWeight.Bold)
                }
                val max = maxOf(comparison.currentLoad, comparison.previousLoad)
                LoadBar(runCatching { LocalDate.parse(post.createdAt).format(shortDate) }.getOrDefault("Сейчас"), comparison.currentLoad, max, mint)
                LoadBar(comparison.previousDate.format(shortDate), comparison.previousLoad, max, Color(0xff7994ac))
            } else Text(if (post.completion == 100) "Все подходы выполнены по плану" else "Нет данных для сравнения",
                color = mint, style = MaterialTheme.typography.bodyMedium)
            post.record?.let { record ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.EmojiEvents, null, tint = Color(0xffffd180))
                    Column {
                        Text("Личный рекорд", color = Color(0xffffd180), style = MaterialTheme.typography.labelLarge)
                        Text(record, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (link) {
                HorizontalDivider(color = track)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Разбор по упражнениям", Modifier.weight(1f), color = mint, style = MaterialTheme.typography.labelLarge)
                    Icon(Icons.Outlined.ChevronRight, null, tint = mint)
                }
            }
        }
    }
}

@Composable private fun RowScope.Stat(value: String, label: String) {
    Column(Modifier.weight(1f)) {
        Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        Text(label, color = muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun LoadBar(date: String, load: Double, max: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(date, Modifier.widthIn(min = 60.dp), style = MaterialTheme.typography.labelMedium, color = muted)
        LinearProgressIndicator(progress = { (load / max).toFloat() }, modifier = Modifier.weight(1f).height(7.dp),
            color = color, trackColor = track)
        Text(number(load), style = MaterialTheme.typography.labelLarge)
    }
}

internal fun LazyListScope.workoutBreakdown(day: JSONObject, viewer: Int) {
    val widget = socialWidget(day)
    val rows = widget?.rows.orEmpty()
    if (rows.isNotEmpty()) {
        item {
            Text("Подходы", style = MaterialTheme.typography.titleMedium)
            val previous = widget?.comparison?.previousDate?.format(shortDate)
            if (rows.any { it.previous != null }) Text("Сейчас / " + (previous ?: "прошлая тренировка"), style = MaterialTheme.typography.bodySmall)
        }
        itemsIndexed(rows) { index, row ->
            FitCard(padding = 12.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text((index + 1).toString().padStart(2, '0'), color = aqua)
                    Text(row.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    row.badge?.let { Text(it, color = aqua, style = MaterialTheme.typography.labelLarge) }
                }
                Text(listOfNotNull(row.current, row.previous).joinToString("  /  "), style = MaterialTheme.typography.bodyMedium)
            }
        }
    } else {
        val exercises = socialSets(day)
        if (exercises.isNotEmpty()) item { Text("Подходы", style = MaterialTheme.typography.titleMedium) }
        exercises.forEach { (name, sets) -> item {
            FitCard(padding = 12.dp) {
                Text(name, fontWeight = FontWeight.SemiBold)
                sets.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        } }
    }
    val notes = ownerRecommendations(day, viewer)
    if (notes.isNotEmpty()) item {
        FitCard(padding = 14.dp) {
            Text("Следующий раз · только вам", color = aqua, style = MaterialTheme.typography.titleSmall)
            notes.forEach { Text(it) }
        }
    }
}
