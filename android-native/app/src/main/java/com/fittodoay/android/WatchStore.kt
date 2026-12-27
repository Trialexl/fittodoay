package com.fittodoay.android

import android.content.Context
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import org.json.JSONObject
import java.util.concurrent.Callable

/** Separate namespace: private watch rows never enter drafts, analytics or archive exports. */
internal class WatchStore(context: Context, token: String) {
    private val db = WorkoutDatabase.get(context)
    private val dao = db.drafts()
    private val owner = "watch:${localAccountKey(token)}"
    val journal = WatchJournal(localAccountKey(token), ::read, ::put)
    fun <T> transaction(action: () -> T): T = db.runInTransaction(Callable { action() })
    fun read(key: String) = dao.watchRow(owner, key)
    fun put(key: String, value: String) = dao.put(listOf(StoredLocalDraft(owner, key, value)))
    fun remove(key: String) = dao.deleteWatchRow(owner, key)
    fun rows(prefix: String) = dao.watchRows(owner, "$prefix%")
    fun observe(scope: String) = dao.observeWatch(owner, "meta:$scope").distinctUntilChanged().map { JSONObject(it ?: "{}") }
    fun history(scope: String) = rows("sample:$scope:").map { JSONObject(it.json) }.sortedBy { it.optLong("ts") }
    fun importHistory(plan: JSONObject, samples: List<JSONObject>) = transaction {
        val scope = watchScope(plan)
        samples.forEach { sample ->
            val key = "sample:$scope:${sample.text("id").lowercase()}"
            if (read(key) == null) put(key, sample.toString())
        }
    }
}
