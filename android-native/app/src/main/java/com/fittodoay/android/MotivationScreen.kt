package com.fittodoay.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable internal fun CommunityBadge(model: AppModel, screen: Screen, icon: @Composable () -> Unit) {
    val count = if (screen == Screen.Social) model.communityBadge else 0
    if (count > 0) BadgedBox(badge = { Badge { Text(if (count > 99) "99+" else count.toString()) } }) { icon() }
    else icon()
}

private val shortDate = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))
private fun LocalDate.weekLabel() = "${format(shortDate)} – ${plusDays(6).format(shortDate)}"

@Composable internal fun WeekPlaceholder(model: AppModel, week: Int = 0) {
    if (model.socialBusy("week-$week") || model.socialBusy("motivation")) LinearProgressIndicator(Modifier.fillMaxWidth())
    else OutlinedButton(onClick = { model.loadMotivation(week) }) { Text("Загрузить соревнования") }
}

internal fun LazyListScope.competitionContent(model: AppModel, awards: () -> Unit, ranking: () -> Unit,
    create: () -> Unit, open: (Int) -> Unit) {
    val data = model.motivation
    if (data == null) {
        item { WeekPlaceholder(model) }
        return
    }
    item {
        Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xff173842), Color(0xff101320))),
            RoundedCornerShape(22.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Моя неделя · ${data.start.weekLabel()}", color = aqua, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${data.done} из ${data.planned}", color = Color.White, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    Text("тренировок по плану", color = Color.LightGray)
                }
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(progress = { data.percent / 100f }, modifier = Modifier.size(82.dp),
                        color = aqua, trackColor = Color.White.copy(alpha = .14f), strokeWidth = 7.dp)
                    Text(if (data.planned > 0) "${data.percent}%" else "—", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.LocalFireDepartment, null, tint = gold)
                Text("${data.streak} нед. подряд", Modifier.weight(1f), color = gold)
                TextButton(onClick = awards) { Text("Награды", color = Color.White); Icon(Icons.Outlined.ChevronRight, null, tint = Color.White) }
            }
        }
    }
    item { SectionAction("Рейтинг друзей", "Весь рейтинг", ranking) }
    if (data.joined) rankingRows(model, data.ranking.take(3)) else item { RankingConsent(model, false) }
    item { SectionAction("Мои челленджи", "+ Создать", create) }
    val games = data.challenges.filterNot { it.status == "invited" }
    if (games.isEmpty()) item { Text("Задайте личную цель или пригласите друзей на 7 дней.") }
    items(games, key = { "challenge-${it.id}" }) { game -> ChallengeCard(game) { open(game.id) } }
}

@Composable private fun SectionAction(title: String, action: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        TextButton(onClick = click) { Text(action) }
    }
}

private fun LazyListScope.rankingRows(model: AppModel, entries: List<RankingEntry>) {
    if (entries.isEmpty()) item { Text("Пока нет участников с планом на эту неделю.") }
    items(entries, key = { "rank-${it.member.id}" }) { row ->
        val user = row.member
        val mine = user.id == model.socialProfile.optInt("id")
        Row(Modifier.fillMaxWidth().background(if (mine) aqua.copy(alpha = .1f) else MaterialTheme.colorScheme.surface,
            RoundedCornerShape(16.dp)).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${row.rank}", color = if (row.rank == 1) gold else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
            SocialAvatar(model, row.avatar, user.name, 38)
            Column(Modifier.weight(1f)) {
                Text(user.name + if (mine) " · вы" else "", fontWeight = FontWeight.Bold)
                Text("${user.done} из ${row.planned} по плану", style = MaterialTheme.typography.bodySmall)
            }
            Text("${row.percent}%", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable private fun RankingConsent(model: AppModel, joined: Boolean) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val enabled = !model.socialBusy("motivation")
    OutlinedButton(enabled = enabled, onClick = {
        if (joined) model.updateMotivation(MotivationAction.Ranking(false)) else confirm = true
    }) { Text(if (joined) "Выйти из рейтинга" else "Участвовать") }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, containerColor = popupSurfaceColor(),
        title = { Text("Участие в рейтинге") },
        text = { Text("Участники увидят ваше имя, фото, число выполненных и запланированных тренировок и процент. Можно выйти в любой момент.") },
        confirmButton = { TextButton(enabled = enabled, onClick = {
            confirm = false
            model.updateMotivation(MotivationAction.Ranking(true))
        }) { Text("Подтвердить") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } })
}

@Composable internal fun RankingDetail(model: AppModel, dismiss: () -> Unit) {
    var week by rememberSaveable { mutableIntStateOf(0) }
    val current = model.motivation
    LaunchedEffect(week, current?.start, current?.joined) {
        if (week == 1 && current?.joined == true) model.loadMotivation(1)
    }
    DetailSurface("Рейтинг друзей", tag = "weekly-ranking", dismiss = dismiss, compact = true) {
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (current == null) WeekPlaceholder(model) else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in 0..1) FilterChip(selected = week == i, onClick = { week = i }, modifier = Modifier.weight(1f),
                    label = { Text(current.start.minusWeeks(i.toLong()).weekLabel()) })
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (current.joined) {
                    val data = if (week == 0) current else model.previousWeek
                    if (data == null) item { WeekPlaceholder(model, week) } else rankingRows(model, data.ranking)
                }
                item {
                    FitCard {
                        Text("Как считаем места", style = MaterialTheme.typography.titleMedium)
                        Text("Завершённые тренировки делим на план недели. За дополнительные занятия бонусов нет. При равном проценте место общее.")
                        Text("Только для участников. Упражнения, веса и закрытые записи не раскрываются.")
                        RankingConsent(model, current.joined)
                    }
                }
            }
        }
    }
}

@Composable internal fun MyAwards(model: AppModel) {
    val awards = model.motivation?.awards ?: return WeekPlaceholder(model)
    var selected by remember { mutableStateOf<Award?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Мои достижения · ${awards.count { it.earned }} из ${awards.size}", style = MaterialTheme.typography.titleLarge)
        awards.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { award ->
                    FitCard(Modifier.weight(1f).clickable { selected = award }, padding = 12.dp) {
                        Icon(if (award.earned) Icons.Outlined.EmojiEvents else Icons.Outlined.Lock, null,
                            tint = if (award.earned) gold else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(award.title, fontWeight = FontWeight.Bold)
                        Text(if (award.earned) award.description else "Пока не получено", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Text("Здесь показаны ваши личные результаты.", style = MaterialTheme.typography.bodySmall)
    }
    selected?.let { award ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(award.title) }, text = { Text(award.description) },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Закрыть") } })
    }
}
