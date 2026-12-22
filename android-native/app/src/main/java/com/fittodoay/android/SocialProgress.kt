package com.fittodoay.android

import org.json.JSONObject

internal fun socialNotes(data: Any): List<JSONObject> = socialNotes(data.rows())
internal fun socialNotes(rows: List<JSONObject>): List<JSONObject> = rows.map { row ->
    val note = JSONObject(row.toString())
    val count = note.optInt("count", 1).coerceAtLeast(1)
    if (note.text("kind") == "like" && count > 1)
        note.put("message", "Ваша тренировка понравилась спортсменам: $count")
    note
}
internal fun updateComment(value: JSONObject, text: String) =
    JSONObject(value.toString()).apply { put("text", text.trim()) }
