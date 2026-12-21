package com.fittodoay.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable internal fun ReviewMessage(
    message: JSONObject, references: List<JSONObject>, pending: Boolean, busy: Boolean,
    open: (JSONObject) -> Unit, exclude: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val items = remember(message, references) { message.array("actions").map { reviewCard(it, references) } }
    val explanation = remember(message) { reviewText(message.text("content")) }
    val status = when (message.text("proposal_status")) {
        "pending" -> if (pending) "Ожидает подтверждения" else "Неактуально"
        "applied" -> "Изменения применены"
        "cancelled" -> "Предложение отклонено"
        else -> null
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (items.isEmpty()) "Ассистент" else "Рекомендации", style = type.titleSmall, fontWeight = FontWeight.SemiBold)
            items.forEachIndexed { index, card ->
                Surface(Modifier.fillMaxWidth(), color = colors.surfaceContainerHigh, shape = RoundedCornerShape(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val link = card.exercise
                        Column(Modifier.weight(1f).then(if (link == null) Modifier else Modifier.clickable { open(link) })
                            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(card.name, style = type.bodyMedium, fontWeight = FontWeight.SemiBold,
                                color = if (link != null) colors.primary else colors.onSurface)
                            card.lines.forEach { Text(it, style = type.bodyMedium) }
                        }
                        if (pending) IconButton(onClick = { exclude(index) }, enabled = !busy) {
                            Icon(Icons.Outlined.Close, "Отменить это изменение: ${card.name}", Modifier.size(19.dp))
                        }
                    }
                }
            }
            if (status != null) {
                val tint = when {
                    pending -> colors.tertiary
                    message.text("proposal_status") == "applied" -> colors.primary
                    else -> colors.onSurfaceVariant
                }
                Surface(color = tint.copy(alpha = .12f), contentColor = tint, shape = RoundedCornerShape(50)) {
                    Text(status, Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = type.labelMedium)
                }
            }
            if (explanation.isNotBlank()) {
                if (items.isNotEmpty()) HorizontalDivider(color = colors.outlineVariant)
                ExerciseMentionText(remember(explanation) { obj("role" to "assistant", "content" to explanation) }, references, open)
            }
        }
    }
}
