package com.fittodoay.watch

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToInt

internal fun reading(value: Float, accuracy: Int, age: Long): Int? =
    if (accuracy > 0 && age in 0..5000L && value in 1f..300f) value.roundToInt() else null

internal fun JSONArray.objects() = List(length()) { getJSONObject(it) }
private fun JSONObject.number(field: String) = opt(field) as? Number
private fun id() = UUID.randomUUID().toString()

internal data class Slot(
    val key: String, val source: String, val name: String, val kg: Double?,
    val reps: Int?, val seconds: Int?, val rest: Int, val done: Boolean,
    val skip: Boolean, val group: String
) {
    val exercise get() = key.substringBefore(':')
    val open get() = !done && !skip
    fun json() = JSONObject().put("key", key).put("source", source).put("name", name)
        .put("kg", kg ?: JSONObject.NULL).put("seconds", seconds ?: JSONObject.NULL)
        .put("reps", reps ?: JSONObject.NULL).put("rest", rest).put("done", done)
        .put("skip", skip).put("group", group)

    companion object {
        fun read(j: JSONObject) = Slot(j.getString("key"), j.getString("source"), j.getString("name"),
            j.number("kg")?.toDouble(), j.number("reps")?.toInt(), j.number("seconds")?.toInt(),
            j.getInt("rest"), j.getBoolean("done"), j.getBoolean("skip"), j.optString("group"))
    }
}

/** A single durable checkpoint contains both optimistic state and the exact retry payloads. */
internal class Session(encoded: String = "{}") {
    private var data = JSONObject(encoded)
    val queue = data.optJSONArray("outbox")?.objects().orEmpty().toMutableList()
    var slots = data.optJSONArray("sets")?.objects().orEmpty().map(Slot::read)
        private set
    val current get() = slots.firstOrNull { it.key == data.optString("selected") && it.open }
        ?: slots.firstOrNull { it.open }
    val until get() = data.optLong("restUntil")
    val account get() = data.optString("account")
    val day get() = data.optInt("day")
    val date get() = data.optString("date")
    fun encode(): String = data.put("outbox", JSONArray(queue)).put("sets", JSONArray(slots.map { it.json() })).toString()

    val scope get() = Triple(account, day, date)
    val started get() = data.optBoolean("started")
    val finished get() = data.optBoolean("finished")
    val active get() = account.isNotEmpty() && day > 0 && started && !finished
    val total get() = data.optInt("restTotal")
    val restKey get() = data.optString("restSlot")
    val owned get() = data.optLong("owned") != 0L && data.optLong("owned") == until
    val previous get() = slots.find { it.key == data.optString("previous", restKey) && !it.open }
        ?: slots.lastOrNull { !it.open }
    val alternatives get() = data.optJSONArray("alternatives")?.objects().orEmpty()
    val playing get() = data.optBoolean("playing")
    val track get() = data.optString("track")
    val notice get() = data.optString("notice")
    val began get() = data.optLong("began")

    private fun matches(e: JSONObject) = e.optString("account") == account && e.optInt("day") == day && e.optString("date") == date

    fun shouldMeasure(visible: Boolean, granted: Boolean) = active && visible && granted
    fun clearReading() { data.remove("bpm") }

    private val localKeys = listOf("selected", "previous", "notice", "began", "ended", "bpm", "ts", "sum", "count", "owned", "skippedRest")
    private fun localKey(j: JSONObject) = "${j.optString("date")}:${j.optInt("day")}"

    fun receive(snapshot: JSONObject, now: Long = System.currentTimeMillis()) {
        if (snapshot.getLong("rev") <= data.optLong("rev", -1)) return
        val same = matches(snapshot)
        val sameAccount = snapshot.getString("account") == account && account.isNotEmpty()
        if (!sameAccount) queue.clear()
        val next = JSONObject(snapshot.toString())
        // Phone selection can change while a watch batch is still offline.
        val history = if (sameAccount) data.optJSONObject("history") ?: JSONObject() else JSONObject()
        if (!same && sameAccount && day > 0) {
            val local = JSONObject()
            for (key in localKeys) local.put(key, data.opt(key))
            history.put(localKey(data), local)
        }
        val previous = if (same) data else history.remove(localKey(next)) as? JSONObject
        if (previous != null) for (key in localKeys) next.put(key, previous.opt(key))
        next.put("history", history)
        // A new sensor registration can still deliver a sample from the previous day.
        if (same) next.put("scopeSince", data.opt("scopeSince"))
        else if (data.has("rev")) next.put("scopeSince", now)
        val owner = next.optLong("owned")
        // An expiry snapshot can race the alarm by a few ms; don't swallow its signal.
        if (same && owned && now - until in 0L..14999L && next.optLong("restUntil") == 0L &&
            next.optBoolean("started") && !next.optBoolean("finished")) {
            next.put("restUntil", until).put("restTotal", total).put("restSlot", restKey)
        }
        data = next
        slots = next.getJSONArray("sets").objects().map(Slot::read)
        for (e in queue.filter(::matches)) {
            when (e.getString("kind")) {
                "start" -> data.put("started", true)
                "finish" -> data.put("finished", true)
                "set" -> {
                    val after = Slot.read(e.getJSONObject("after"))
                    replace(after)
                    val before = Slot.read(e.getJSONObject("before"))
                    if (before.open && after.done || before.done && after.open && e.optLong("restUntil") == 0L)
                        timer(e.optLong("restUntil"), e.optInt("restTotal"), after.key)
                }
                "rest" -> timer(e.getLong("restUntil"), e.getInt("restTotal"), e.getString("restSlot"))
            }
        }
        if (!active) timer(0, 0, "")
        data.put("owned", if (owner == until) owner else 0L)
    }

    private fun event(kind: String) = JSONObject().put("kind", kind).put("id", id())
        .put("account", account).put("day", day).put("date", date)

    // Only the first pulse batch can be in flight. Never mutate its retry body.
    private fun JSONObject.isPulse() = optString("kind") == "pulse"
    fun outgoing() = listOfNotNull(queue.firstOrNull { !it.isPulse() }, queue.firstOrNull { it.isPulse() })

    val average get() = data.optInt("count").takeIf { it > 0 }?.let { data.optInt("sum") / it }
    fun fresh(now: Long) = data.optInt("bpm").takeIf {
        active && it in 1..300 && now - data.optLong("ts") in 0L..10000L
    }

    fun pulse(bpm: Int, ts: Long) {
        if (!active || bpm !in 1..300 || ts <= data.optLong("ts")) return
        if (ts < data.optLong("scopeSince")) return
        // A sensor callback can arrive after completion for a reading taken during the set.
        // Extending recovery shifts both the deadline and duration by the same amount.
        val skipped = data.optJSONObject("skippedRest")?.takeIf { ts < it.getLong("end") }
        val resting = if (skipped != null) ts >= skipped.getLong("start")
            else ts < until && (total <= 0 || ts >= until - total * 1000L)
        val key = skipped?.getString("slot") ?: if (ts < until) restKey else current?.key.orEmpty()
        val exercise = key.substringBefore(':').toIntOrNull()
        val index = key.substringAfter(':', "").toIntOrNull()
        val valid = exercise != null && index != null
        val sample = JSONObject().put("id", id()).put("ts", ts).put("bpm", bpm)
            .put("phase", if (resting) "rest" else "work")
            .put("template_exercise_id", if (valid) exercise else JSONObject.NULL)
            .put("set_index", if (valid) index else JSONObject.NULL)
        val head = queue.firstOrNull { it.isPulse() }
        val tail = queue.lastOrNull { it.isPulse() }
        if (tail != null && tail !== head && matches(tail) && tail.getJSONArray("samples").length() < 100)
            tail.getJSONArray("samples").put(sample)
        else queue += event("pulse").put("samples", JSONArray().put(sample))
        data.put("bpm", bpm).put("ts", ts).put("sum", data.optInt("sum") + bpm)
            .put("count", data.optInt("count") + 1)
    }

    fun ack(reply: JSONObject) {
        val item = outgoing().find { it.getString("id") == reply.optString("id") } ?: return
        if (item.getString("account") != reply.optString("account") || item.getInt("day") != reply.optInt("day")) return
        when (reply.optString("status")) {
            "conflict" -> data.put("notice", "Сверить на телефоне")
            "rejected" -> data.put("notice", "Телефон отклонил запись")
            "ok" -> Unit
            else -> return
        }
        queue.remove(item)
    }

    fun start(now: Long) {
        if (started || finished || slots.isEmpty() || account.isEmpty() || day <= 0) return
        queue += event("start")
        data.put("started", true).put("began", now)
    }

    fun elapsed(time: Long): Long? {
        if (began <= 0L || finished && !data.has("ended")) return null
        val end = if (finished) data.getLong("ended") else time
        return (end - began).coerceAtLeast(0L) / 1000L
    }

    fun finish(time: Long = System.currentTimeMillis()) {
        if (!active || slots.none { it.done }) return
        queue += event("finish").put("early", slots.any { !it.done })
        data.put("finished", true).put("ended", time)
        timer(0, 0, "")
    }

    fun music(command: String) {
        if (account.isNotEmpty() && day > 0) queue += event("music").put("command", command)
    }

    fun select(key: String) {
        if (slots.any { it.key == key && it.open }) data.put("selected", key)
    }

    fun browse(direction: Int) {
        val movements = slots.filter { it.open }.distinctBy { it.exercise }
        val position = movements.indexOfFirst { it.exercise == current?.exercise }
        movements.getOrNull(position + direction)?.let { select(it.key) }
    }

    private fun timer(deadline: Long, seconds: Int, key: String) {
        data.put("restUntil", deadline).put("restTotal", seconds)
            .put("restSlot", if (deadline > 0) key else "").put("owned", deadline)
    }

    fun rest(extend: Boolean, at: Long = 0L) {
        if (!active || until <= at) return
        if (extend) {
            timer(until + 15000L, total + 15, restKey)
        } else {
            // Preserve measurement boundaries locally, not in the cancellation sent to the phone.
            if (at > 0) data.put("skippedRest", JSONObject()
                .put("start", if (total > 0) until - total * 1000L else 0L)
                .put("end", at).put("slot", restKey))
            timer(0, 0, "")
        }
        queue += event("rest").put("restUntil", until).put("restTotal", total).put("restSlot", restKey)
    }

    fun claim(now: Long): Boolean {
        if (!active || !owned || now < until) return false
        data.remove("owned")
        return true
    }

    private fun replace(after: Slot) {
        slots = slots.map { if (it.key == after.key) after else it }
    }

    fun edit(before: Slot, after: Slot) {
        if (finished || before !in slots || before.key != after.key || before == after) return
        replace(after)
        queue += event("set").put("before", before.json()).put("after", after.json())
            .put("restUntil", until).put("restTotal", total)
    }

    fun undo(before: Slot) {
        if (!active || before !in slots || before.open) return
        if (restKey == before.key) {
            // Phone TimerStore only handles explicit rest events, not set edits.
            if (!owned && until > 0) rest(false) else timer(0, 0, "")
        }
        edit(before, before.copy(done = false, skip = false))
        select(before.key)
    }

    fun complete(now: Long, skip: Boolean = false) {
        val before = current ?: return
        if (!active || (!skip && until > now)) return
        val index = slots.indexOf(before)
        if (!skip) {
            val seconds = if (slots.all { it.key == before.key || it.done }) 10 else before.rest
            timer(if (seconds == 0) 0L else now + seconds * 1000L, seconds, before.key)
        }
        edit(before, before.copy(done = !skip, skip = skip))
        data.put("previous", before.key).put("selected", slots.drop(index + 1).firstOrNull { it.open }?.key.orEmpty())
    }
}