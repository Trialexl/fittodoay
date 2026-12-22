package com.fittodoay.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable private fun KindIcon(kind: ChallengeKind) {
    Icon(when (kind) {
        ChallengeKind.PERSONAL -> Icons.Outlined.TrackChanges
        ChallengeKind.RACE -> Icons.Outlined.EmojiEvents
        ChallengeKind.TEAM -> Icons.Outlined.Groups
    }, null, Modifier.size(32.dp), tint = if (kind == ChallengeKind.RACE) gold else aqua)
}

private val Challenge.period: String get() {
    val format = DateTimeFormatter.ofPattern("dd.MM")
    return "${LocalDate.parse(start).format(format)} – ${LocalDate.parse(end).format(format)}"
}

@Composable internal fun ChallengeCard(game: Challenge, open: (() -> Unit)? = null) {
    FitCard(if (open == null) Modifier else Modifier.clickable(onClick = open), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KindIcon(game.kind)
            Column(Modifier.weight(1f)) {
                Text(game.title, fontWeight = FontWeight.Bold)
                Text("${game.kind.label} · ${game.period}", style = MaterialTheme.typography.bodySmall)
                if (game.status == "finished") Text("Завершён", style = MaterialTheme.typography.labelMedium)
            }
            if (open != null) Icon(Icons.Outlined.ChevronRight, "Подробнее")
        }
        LinearProgressIndicator(progress = { (game.done.toFloat() / game.goal.coerceAtLeast(1)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(7.dp), color = aqua)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val prefix = if (game.kind == ChallengeKind.RACE) "Лидер: " else ""
            Text("$prefix${game.done} из ${game.goal} тренировок", Modifier.weight(1f))
            if (game.kind != ChallengeKind.PERSONAL) {
                Icon(Icons.Outlined.Groups, "Участники")
                Text(" ${game.members.size}")
            }
        }
    }
}

@Composable internal fun ChallengeDetail(model: AppModel, id: Int, dismiss: () -> Unit) {
    val game = model.motivation?.challenges?.find { it.id == id && it.status != "invited" }
    DetailSurface("Челлендж", tag = "challenge-detail", compact = true, dismiss = dismiss) {
        if (game == null) {
            if (model.socialBusy("motivation")) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Text(model.error ?: "Челлендж недоступен")
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { ChallengeCard(game) }
            item {
                Text(when (game.kind) {
                    ChallengeKind.PERSONAL -> "Личная цель"
                    ChallengeKind.RACE -> "Кто первым дойдёт до цели"
                    ChallengeKind.TEAM -> "Вклад команды"
                }, style = MaterialTheme.typography.titleLarge)
            }
            items(game.members, key = { it.id }) { member ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SocialAvatar(model, "", member.name, 36)
                    Text(member.name, Modifier.weight(1f))
                    Text("${member.done}", color = aqua, fontWeight = FontWeight.Bold)
                }
            }
            if (game.pending > 0) item { Text("Ожидают ответа: ${game.pending}") }
            item { Text(if (game.kind == ChallengeKind.PERSONAL) "Результат виден только вам." else "Участникам видны только счётчики.") }
        }
    }
}

internal fun LazyListScope.challengeInvitations(model: AppModel, accepted: (Int) -> Unit) {
    val data = model.motivation
    if (data == null) {
        item { WeekPlaceholder(model) }
        return
    }
    items(data.invitations, key = { "invitation-${it.id}" }) { game ->
        FitCard {
            Text("Приглашение · ${game.kind.label}", color = MaterialTheme.colorScheme.primary)
            Text(game.title, style = MaterialTheme.typography.titleLarge)
            val scope = if (game.kind == ChallengeKind.TEAM) "на всех" else "на человека"
            Text("${game.period} · ${game.goal} тренировок $scope. Участники увидят ваш счёт, но не содержание тренировок.")
            val enabled = !model.socialBusy("motivation")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = enabled, onClick = { model.updateMotivation(MotivationAction.Respond(game.id, true)) { accepted(game.id) } }) { Text("Принять") }
                TextButton(enabled = enabled, onClick = { model.updateMotivation(MotivationAction.Respond(game.id, false)) }) { Text("Отклонить") }
            }
        }
    }
}

@Composable internal fun ChallengeCreator(model: AppModel, dismiss: () -> Unit, created: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf<ChallengeKind?>(null) }
    val kind = mode
    val saving = model.socialBusy("motivation")
    DetailSurface(kind?.let { "${it.label} · 7 дней" } ?: "Какой челлендж?", tag = "create-challenge", compact = true,
        dismiss = { if (!saving) dismiss() }) {
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (kind == null) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(ChallengeKind.entries) { option ->
                    FitCard(Modifier.clickable { mode = option }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            KindIcon(option)
                            Column {
                                Text(option.label, fontWeight = FontWeight.Bold)
                                Text(option.hint, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        } else {
            var title by rememberSaveable(kind) { mutableStateOf("") }
            var goal by rememberSaveable(kind) { mutableIntStateOf(kind.goals.first()) }
            var selected by rememberSaveable(kind) { mutableStateOf(listOf<Int>()) }
            val group = kind != ChallengeKind.PERSONAL
            LaunchedEffect(kind) { if (group) model.loadSocialList("friends") }
            val friends = if (group) model.socialList("friends").rows.map { parseSocialUser(it.optJSONObject("user") ?: it) }
                .filter { it.id > 0 && it.id != model.socialProfile.optInt("id") } else emptyList()
            val ids = friends.map { it.id }.intersect(selected.toSet())
            TextButton(onClick = { mode = null }, enabled = !saving) { Text("← Назад") }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    OutlinedTextField(title, { title = it.take(44) }, Modifier.fillMaxWidth(), enabled = !saving,
                        singleLine = true, label = { Text("Название челленджа") })
                }
                item {
                    Text("Цель · тренировок " + if (kind == ChallengeKind.TEAM) "на всех" else "на человека")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        kind.goals.forEach { n -> FilterChip(selected = goal == n, onClick = { goal = n }, enabled = !saving, label = { Text("$n") }) }
                    }
                }
                if (group) {
                    item { Text("Пригласить друзей · выбрано: ${ids.size}", fontWeight = FontWeight.Bold) }
                    if (friends.isEmpty() && !model.socialBusy("page-friends")) item {
                        Text("Для приглашения нужны взаимные подписки. Найдите друзей во вкладке «Друзья».")
                    }
                    items(friends, key = { it.id }) { friend ->
                        val checked = friend.id in ids
                        Row(Modifier.fillMaxWidth().toggleable(checked, enabled = !saving, role = Role.Checkbox) {
                            selected = if (it) selected + friend.id else selected - friend.id
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SocialAvatar(model, friend.avatarUrl, friend.displayName, 38)
                            Column(Modifier.weight(1f)) {
                                Text(friend.displayName)
                                if (friend.nickname.isNotBlank()) Text("@${friend.nickname}", style = MaterialTheme.typography.bodySmall)
                            }
                            Checkbox(checked, onCheckedChange = null)
                        }
                    }
                    socialMore(model, "friends")
                    item { Text("Участники увидят только счётчики, без содержания тренировок.", style = MaterialTheme.typography.bodySmall) }
                }
            }
            Button(onClick = { model.updateMotivation(MotivationAction.Create(title, kind, goal, ids), created) },
                enabled = !saving && title.isNotBlank() && (!group || ids.isNotEmpty()),
                modifier = Modifier.fillMaxWidth()) { Text("Создать челлендж") }
        }
    }
}
