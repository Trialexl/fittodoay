package com.fittodoay.android

import org.json.JSONObject
import org.json.JSONArray

internal fun watchScope(plan: JSONObject) = "${plan.text("date")}:${plan.optInt("id")}"
internal fun JSONObject.child(name: String) = optJSONObject(name) ?: JSONObject().also { put(name, it) }
internal fun watchProjection(plan: JSONObject, meta: JSONObject) = watchSlots(plan).map { slot ->
    val overlay = meta.optJSONObject("edits")?.optJSONObject(slot.text("key"))
    if (overlay == null) slot else {
        slot.put("source", overlay.text("source")).put("name", overlay.text("name"))
        if (!slot.optBoolean("done")) for (field in listOf("kg", "reps", "seconds", "skip")) slot.put(field, overlay.opt(field))
        slot
    }
}

/** All writes, including the projected workout outbox, run inside one Room transaction. */
internal class WatchJournal(private val account: String, private val read: (String) -> String?, private val write: (String, String) -> Unit) {
    fun meta(plan: JSONObject) = JSONObject(read("meta:${watchScope(plan)}") ?: "{}")
    fun save(plan: JSONObject, meta: JSONObject) = write("meta:${watchScope(plan)}", meta.toString())

    fun accept(plan: JSONObject, event: JSONObject, stage: (JSONObject) -> Unit): String {
        val id = event.text("id")
        if (account.isEmpty() || event.text("account") != account || !id.isWatchUuid() || plan.optInt("id") <= 0 ||
            plan.optInt("id") != event.optInt("day") || plan.text("date") != event.text("date")) return "rejected"
        val scope = watchScope(plan)
        val receipt = "receipt:$scope:$id"
        // Retry bytes must describe the original event. Do not retain a second copy of health data.
        val fingerprint = java.security.MessageDigest.getInstance("SHA-256").digest(event.toString().encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        read(receipt)?.let { stored ->
            if (':' !in stored) return stored // receipts from an earlier development build
            return if (stored.substringAfter(':') == fingerprint) stored.substringBefore(':') else "rejected"
        }
        val meta = meta(plan)
        val slots = watchProjection(plan, meta)
        var status = "ok"
        val kind = event.text("kind")
        if (plan.finishedEarly && kind !in listOf("pulse", "music", "finish")) return "rejected"
        when (kind) {
            "pulse" -> {
                val samples = event.array("samples")
                val keys = slots.map { it.text("key") }.toSet()
                if (samples.size !in 1..100 || samples.size != event.optJSONArray("samples")?.length()) return "rejected"
                val fresh = linkedMapOf<String, JSONObject>()
                for (s in samples) {
                    if (!validPulse(s, keys)) return "rejected"
                    val key = "sample:$scope:${s.text("id").lowercase()}"
                    val old = fresh[key] ?: read(key)?.let(::JSONObject)
                    if (old == null) fresh[key] = s
                    else if (s.keys().asSequence().any { old.text(it) != s.text(it) }) return "rejected"
                }
                if (fresh.isNotEmpty()) meta.put("samplesRevision", meta.optLong("samplesRevision") + 1L).put("linked", true)
                fresh.forEach { (key, s) ->
                    write(key, s.toString())
                    if (s.optLong("ts") > (meta.optJSONObject("latest")?.optLong("ts") ?: -1L)) meta.put("latest", s)
                }
                if (fresh.isNotEmpty()) write("pending:$scope:$id", obj("workout_day" to plan.getInt("id"), "samples" to JSONArray(fresh.values.toList())).toString())
            }
            "music" -> {
                if (event.text("command") !in listOf("play", "pause", "next", "prev")) return "rejected"
                write("music:$scope:$id", event.text("command"))
            }
            "start" -> { meta.remove("started"); meta.put("paired", true) }
            "finish" -> {
                if (event.opt("early") !is Boolean || (!meta.hasWatchConflict && slots.none { it.optBoolean("done") })) return "rejected"
                if (!meta.hasWatchConflict && event.optBoolean("early") != slots.any { !it.optBoolean("done") }) return "rejected"
                meta.put("finish", if (event.optBoolean("early")) "early" else "normal").put("restUntil", 0L)
            }
            "set", "rest" -> {
                if (kind == "rest") meta.put("handoff", event)
                var restKey = event.text("restSlot")
                if (event.optLong("restUntil", -1) < 0 || event.optInt("restTotal", -1) < 0) return "rejected"
                if (kind == "set") {
                    val before = event.optJSONObject("before") ?: return "rejected"
                    val after = event.optJSONObject("after")?.let { JSONObject(it.toString()) } ?: return "rejected"
                    val key = after.text("key")
                    val current = slots.find { it.text("key") == key } ?: return "rejected"
                    if (key != before.text("key") || after.opt("done") !is Boolean || after.opt("skip") !is Boolean ||
                        after.optBoolean("skip") && after.optBoolean("done")) return "rejected"
                    val source = watchSlots(plan).find { it.text("source") == after.text("source") } ?: return "rejected"
                    after.put("name", source.text("name")).put("rest", current.optInt("rest")).put("group", current.text("group"))
                    val conflicts = meta.child("conflicts")
                    when (if (conflicts.has(key)) "conflict" else watchMerge(current, before, after)) {
                        "same" -> {
                            // A matching offline edit acknowledges existing work, not a new timer or finish change.
                            write(receipt, "ok:$fingerprint")
                            return "ok"
                        }
                        "apply" -> apply(meta, after, stage)
                        "conflict" -> { conflicts.put(key, after); status = "conflict" }
                    }
                    meta.put("paired", true)
                    meta.remove("finish")
                    restKey = if (before.optBoolean("done") || !after.optBoolean("done")) meta.text("restSlot") else key
                } else if (restKey.isNotEmpty() && slots.none { it.text("key") == restKey }) return "rejected"
                meta.put("restUntil", event.getLong("restUntil")).put("restTotal", event.getInt("restTotal")).put("restSlot", restKey)
            }
            else -> return "rejected"
        }
        save(plan, meta)
        write(receipt, "$status:$fingerprint")
        return status
    }

    private fun apply(meta: JSONObject, slot: JSONObject, stage: (JSONObject) -> Unit) {
        meta.child("edits").put(slot.text("key"), slot)
        stage(slot)
    }

    fun resolve(plan: JSONObject, key: String, watch: Boolean, stage: (JSONObject) -> Unit) {
        val meta = meta(plan)
        val after = meta.child("conflicts").remove(key) as? JSONObject ?: return
        if (watch) apply(meta, after, stage)
        if (!meta.hasWatchConflict && meta.has("finish")) {
            // Resolution may leave a slot open, invalidating the previously confirmed finish mode.
            val incomplete = watchProjection(plan, meta).any { slot ->
                !(if (watch && slot.text("key") == key) after else slot).optBoolean("done")
            }
            if ((meta.text("finish") == "early") != incomplete) meta.remove("finish")
        }
        save(plan, meta)
    }
}
internal fun watchState(account: String, plan: JSONObject, meta: JSONObject, rev: Long, now: Long,
                       timer: JSONObject? = null, playing: Boolean = false, track: String = ""): JSONObject {
    if (account.isEmpty()) return obj("account" to "", "day" to 0, "rev" to rev, "sets" to JSONArray())
    val slots = watchProjection(plan, meta)
    val pending = timer?.optJSONObject("pending")
    val pendingKey = "${pending?.optJSONObject("exercise")?.optInt("template_exercise_id")}:${pending?.optJSONObject("set")?.optInt("set_index")}"
    if (pending != null) slots.find { it.text("key") == pendingKey }?.let { slot ->
        slot.put("done", true)
        if (!slot.isNull("kg")) slot.put("kg", pending.optDouble("weight", slot.optDouble("kg")))
        if (!slot.isNull("reps")) slot.put("reps", pending.optInt("reps", slot.optInt("reps")))
        if (!slot.isNull("seconds")) slot.put("seconds", pending.optInt("time", slot.optInt("seconds")))
    }
    val finished = plan.text("status") in finishedStatuses || meta.text("finish").isNotEmpty()
    val until = (timer?.optLong("end_at") ?: meta.optLong("restUntil")).takeIf { it > now && !finished } ?: 0L
    val alternatives = watchSlots(plan).distinctBy { it.text("source") }.map { obj("source" to it.text("source"), "name" to it.text("name")) }
    return obj("account" to account, "day" to plan.optInt("id"), "date" to plan.text("date"), "rev" to rev,
        "started" to ((meta.watchSession && meta.optBoolean("paired")) || slots.any { it.optBoolean("done") }),
        "finished" to finished, "restUntil" to until,
        "restTotal" to if (until == 0L) 0 else timer?.optInt("duration") ?: meta.optInt("restTotal"),
        "restSlot" to if (until == 0L) "" else if (pending != null) pendingKey else meta.text("restSlot"),
        "sets" to JSONArray(slots), "alternatives" to JSONArray(alternatives), "playing" to playing, "track" to track.take(140))
}
