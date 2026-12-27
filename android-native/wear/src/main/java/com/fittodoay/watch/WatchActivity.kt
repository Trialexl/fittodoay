package com.fittodoay.watch

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class WatchActivity : ComponentActivity() {
    private val app get() = application as WatchApp
    private var resumed by mutableStateOf(false)
    private var asked = false
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) measure() else app.sensor.value = "Нет доступа к пульсу"
    }

    private fun measure() {
        if (!resumed || !app.state.value.active) return
        if (app.state.value.shouldMeasure(resumed, canMeasure())) {
            try { startForegroundService(Intent(this, PulseService::class.java)) }
            catch (_: RuntimeException) { app.sensor.value = "Пульс недоступен" }
        } else if (!asked) {
            app.change(app.state.value) { clearReading() }
            asked = true
            permission.launch(Manifest.permission.BODY_SENSORS)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        app.visible = true
        app.hello()
    }

    override fun onPause() {
        app.visible = false
        resumed = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by app.state.collectAsState()
            LaunchedEffect(state.scope, state.active, resumed) { measure() }
            key(state.scope, state.started, state.finished) {
                Face(app, state) { asked = false; measure() }
            }
        }
    }
}

private val mint = Color(0xffa9e7c7)
private val violet = Color(0xffc298ff)
private val gray = Color(0xffb7bac8)
private val panel = Color(0xff272832)
private val red = Color(0xffff909e)
private fun Double?.label() = this?.toString()?.removeSuffix(".0")?.replace('.', ',') ?: "—"
private fun Slot.amount() = seconds?.let { "$it с" } ?: "${reps ?: "—"} повт."
private fun Slot.metrics() = "${kg.label()} кг · ${amount()}"
private fun clock(seconds: Long) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

@Composable private fun Label(text: String, size: Int = 12, color: Color = Color.White, lines: Int = 1) {
    BasicText(text, style = TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center), maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable private fun Chip(text: String, color: Color = panel, modifier: Modifier = Modifier,
                             description: String = text, size: Int = 13, action: () -> Unit) {
    Box(modifier.defaultMinSize(minWidth = 36.dp, minHeight = 36.dp).clip(CircleShape)
        .background(color).clickable(role = Role.Button, onClick = action)
        .semantics { contentDescription = description }.padding(horizontal = 5.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center) {
        Label(text, size, if (color == panel) Color.White else Color.Black, 2)
    }
}

@Composable private fun Line(content: @Composable RowScope.() -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

private enum class Page { Main, Menu, Plan, Group, Choice, Swap, Edit, Music, Summary }

@Composable private fun Face(app: WatchApp, s: Session, request: () -> Unit) {
    val online by app.connected.collectAsState()
    val failure by app.failure.collectAsState()
    val sensor by app.sensor.collectAsState()
    var page by remember { mutableStateOf(Page.Main) }
    var draft by remember { mutableStateOf<Slot?>(null) }
    var original by remember { mutableStateOf<Slot?>(null) }
    var weight by remember { mutableStateOf(true) }
    var time by remember { mutableLongStateOf(now()) }
    LaunchedEffect(s.active) { while (s.active) { time = now(); delay(300) } }
    val left = (s.until - time + 999).coerceAtLeast(0L) / 1000
    val resting = s.active && left > 0
    val x = s.current
    val done = s.slots.count { it.done }
    val groups = s.slots.groupBy { it.exercise }
    val selected = s.slots.find { it.key == original?.key }
    val summary = s.finished || (s.active && x == null && !resting)
    val view = if (page == Page.Main && summary) Page.Summary else page
    val accent = if (resting || !s.started) violet else mint
    val progress = if (resting) left.toFloat() / s.total.coerceAtLeast(1) else done.toFloat() / s.slots.size.coerceAtLeast(1)
    val status = when {
        failure -> "Ошибка записи"
        !online -> "Офлайн"
        s.notice.isNotBlank() -> "Сверить"
        s.queue.any { it.optString("kind") != "pulse" } -> "Синхр."
        else -> "●"
    }
    fun main() { page = Page.Main }
    fun change(action: Session.() -> Unit) { app.change(s, action); main() }
    fun editor(slot: Slot, kg: Boolean = true, replacement: Slot = slot) {
        original = slot; draft = replacement; weight = kg; page = Page.Edit
    }
    fun adjust(step: Int) {
        val d = draft ?: return
        draft = when {
            weight -> d.copy(kg = ((d.kg ?: 0.0) + step * 2.5).coerceIn(0.0, 500.0))
            d.seconds != null -> d.copy(seconds = (d.seconds + step).coerceIn(1, 3600))
            else -> d.copy(reps = ((d.reps ?: 0) + step).coerceIn(1, 999))
        }
    }
    fun back() {
        page = when (page) {
            Page.Group -> Page.Plan
            Page.Choice -> Page.Group
            else -> Page.Main
        }
    }
    BackHandler(page != Page.Main) { back() }
    val scroll = remember(view, resting) { ScrollState(0) }
    val focus = remember { FocusRequester() }
    val coroutine = rememberCoroutineScope()
    val latest by rememberUpdatedState(s)
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xff191923), Color.Black)))
        .onRotaryScrollEvent {
            val delta = it.verticalScrollPixels
            if (view == Page.Edit) adjust(if (delta > 0) 1 else -1)
            else coroutine.launch { scroll.scroll { scrollBy(delta) } }
            true
        }.focusRequester(focus).focusable()
        .pointerInput(view, s.scope, s.active) {
            var distance = 0f
            detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
                if (kotlin.math.abs(distance) > 24.dp.toPx()) {
                    if (view == Page.Main && latest.active) app.change(latest) { browse(if (distance < 0) 1 else -1) }
                    else if (distance > 0) back() else if (view == Page.Main) page = Page.Menu
                }
            }) { event, amount -> event.consume(); distance += amount }
        }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(4.dp)) {
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            drawArc(Color.White.copy(alpha = .09f), 0f, 360f, false, style = stroke)
            drawArc(accent, -90f, 360 * progress.coerceIn(0f, 1f), false, style = stroke)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).verticalScroll(scroll)
            .padding(vertical = if (view == Page.Main) 12.dp else 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            when (view) {
                Page.Main -> if (s.slots.isEmpty()) {
                    Label("fitTODOay", 19, mint)
                    Label("Откройте тренировку на телефоне", 13, gray, 2)
                    Chip("Обновить", violet) { app.hello() }
                } else if (!s.started) {
                    Label("fitTODOay", 18, mint)
                    Label(s.date, 14, violet)
                    Label("Упражнения: ${groups.size} · Подходы: ${s.slots.size}", 11, gray)
                    Chip("▶  Начать", violet) { change { start(now()) } }
                    Chip("Посмотреть план") { page = Page.Plan }
                } else {
                    Line {
                        Label(status, 10, if (online && !failure) mint else red)
                        Label("♥ ${s.fresh(time) ?: "—"}", 17, red)
                    }
                    if (resting) {
                        Label(if (s.slots.isNotEmpty() && s.slots.all { it.done }) "Отличная работа!" else "Восстановление", 11, violet)
                        Label(clock(left), 28)
                        Label("Далее · ${x?.name ?: "Итоги"}", 12)
                        if (x != null) Label(x.metrics(), 11, gray)
                        Line {
                            Chip("+15 с") { change { if (until == s.until) rest(true, now()) } }
                            Chip("Пропустить", violet) { change { if (until == s.until) rest(false, now()) } }
                        }
                        Line {
                            s.slots.find { it.key == s.restKey && it.done }?.let { last ->
                                Chip("Отменить подход", size = 10) { change { undo(last) } }
                            }
                            Chip("•••", description = "Меню") { page = Page.Menu }
                        }
                    } else if (x != null) {
                        val sets = groups.getValue(x.exercise)
                        val count = "${sets.indexOf(x) + 1}/${sets.size}"
                        Label(if (x.group.isEmpty()) "Подход $count" else "Суперсет · Круг $count", 12, mint)
                        Label(x.name, 16, lines = 2)
                        Line {
                            Chip("${x.kg.label()} кг", modifier = Modifier.weight(1f), size = 16) { editor(x) }
                            Chip(x.amount(), modifier = Modifier.weight(1f), size = 15) { editor(x, false) }
                        }
                        Line {
                            Chip("☰", description = "Меню") { page = Page.Menu }
                            Chip("✓ Готово", mint) { change { if (current == x) complete(now()) } }
                            Chip("♫", description = "Музыка") { page = Page.Music }
                        }
                        Label(if (groups.size <= 10) groups.keys.joinToString(" ") { if (it == x.exercise) "●" else "·" }
                            else "${groups.keys.indexOf(x.exercise) + 1}/${groups.size}", 12, mint)
                    }
                }
                Page.Menu -> {
                    Label("Тренировка", 15)
                    Label(s.notice.ifBlank { status }, 11, gray)
                    Line {
                        Chip("План") { page = Page.Plan }
                        Chip("Музыка") { page = Page.Music }
                    }
                    if (s.active) {
                        if (x != null) Line {
                            Chip("Заменить") { page = Page.Swap }
                            Chip("Пропуск") { change { if (current == x) complete(now(), true) } }
                        }
                        s.previous?.let { last -> Chip("Отменить подход") { change { undo(last) } } }
                        Chip("♥ ${s.fresh(time)?.toString() ?: sensor.ifBlank { "Пульс" }}", size = 11) { request() }
                        if (done > 0) Chip("Завершить", red) { page = Page.Summary }
                    }
                }
                Page.Plan -> {
                    Label("План · $done/${s.slots.size}", 15, accent)
                    groups.values.forEach { sets ->
                        Chip("${sets.first().name} · ${sets.count { it.done }}/${sets.size}", modifier = Modifier.fillMaxWidth()) {
                            original = sets.first(); page = Page.Group
                        }
                    }
                }
                Page.Group -> {
                    Label(selected?.name.orEmpty(), 15, lines = 2)
                    groups[selected?.exercise].orEmpty().forEachIndexed { index, slot ->
                        val mark = if (slot.done) "✓" else if (slot.skip) "Пропуск" else "${index + 1}."
                        Chip("$mark ${slot.metrics()}") { original = slot; page = Page.Choice }
                    }
                }
                Page.Choice -> if (selected != null) {
                    Label(selected.name, 15, lines = 2); Label(selected.metrics())
                    if (!s.finished) {
                        Chip("Исправить", mint) { editor(selected) }
                        if (s.active) Chip(if (selected.done) "Отменить запись" else "К подходу") {
                            change { if (selected.open) select(selected.key) else undo(selected) }
                        }
                    }
                }
                Page.Swap -> if (x != null) {
                    Label("Замена подхода", 14, violet)
                    Label("Проверьте вес и объём", 11, gray)
                    s.alternatives.filterNot { it.optString("source") == x.source }.forEach { option ->
                        Chip(option.optString("name")) {
                            editor(x, true, x.copy(name = option.getString("name"), source = option.getString("source"), kg = null))
                        }
                    }
                }
                Page.Edit -> draft?.let { d ->
                    Label(if (weight) "Вес · кг" else if (d.seconds != null) "Секунды" else "Повторения", 13, mint)
                    Label(d.name, 14, lines = 2)
                    Line {
                        Chip("−", size = 20) { adjust(-1) }
                        Label(if (weight) d.kg.label() else (d.seconds ?: d.reps ?: "—").toString(), 20)
                        Chip("+", size = 20) { adjust(1) }
                    }
                    Chip(if (weight) d.amount() else "${d.kg.label()} кг") { weight = !weight }
                    if (selected == original && selected != null) Chip("Сохранить", mint) { change { edit(selected, d) } }
                    else Label("Подход изменён на телефоне", 11, red, 2)
                }
                Page.Music -> {
                    Label("На телефоне", 12, violet); Label(s.track.ifBlank { "Музыка" }, 16, lines = 2)
                    if (online) Line {
                        Chip("|◀", description = "Предыдущий") { app.change(s) { music("prev") } }
                        Chip(if (s.playing) "Ⅱ" else "▶", mint, description = if (s.playing) "Пауза" else "Играть") {
                            app.change(s) { music(if (playing) "pause" else "play") }
                        }
                        Chip("▶|", description = "Следующий") { app.change(s) { music("next") } }
                    } else Label("Нет связи", 13, red)
                }
                Page.Summary -> {
                    val early = done < s.slots.size
                    Label(if (s.finished) "Тренировка завершена" else "Итоги", 14, accent, 2)
                    val volume = s.slots.filter { it.done && it.kg != null && it.reps != null }.map { it.kg!! * it.reps!! }
                    if (volume.isNotEmpty()) Label("${volume.sum().label()} кг", 20)
                    Label("$done из ${s.slots.size} подходов")
                    s.elapsed(time)?.let { Label(clock(it), 12, gray) }
                    s.average?.let { Label("♥ $it в среднем", 13, red) }
                    Label(if (early) "Без публикации" else "Публикация по настройкам после сверки", 11, gray, 2)
                    Label(s.notice.ifBlank { status }, 11, mint)
                    if (!s.finished && done > 0) Chip(if (early) "Досрочно" else "Завершить", if (early) red else mint) {
                        change { if (slots == s.slots) finish() }
                    }
                    Chip(if (s.finished) "Результаты" else "К плану") { page = Page.Plan }
                    if (!s.finished && page == Page.Main) Chip("Меню") { page = Page.Menu }
                }
            }
            if (page != Page.Main) Chip("Назад") { back() }
        }
    }
}