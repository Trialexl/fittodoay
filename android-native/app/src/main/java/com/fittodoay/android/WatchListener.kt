package com.fittodoay.android

import android.content.ComponentName
import android.content.Context
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** GMS delivers messages on a binder-backed worker even when there is no Activity. */
class WatchListener : WearableListenerService() {
    override fun onMessageReceived(message: MessageEvent) {
        if (message.path !in listOf("/fit/v1/hello", "/fit/v1/event") || message.data.size > 100_000) return
        runCatching {
            runBlocking(Dispatchers.IO) {
                val event = if (message.path.endsWith("event")) JSONObject(message.data.decodeToString()) else null
                WatchLink.exchange(applicationContext, message.sourceNodeId, event)
            }
        }
    }
}

internal object WatchLink {
    private val lock = Mutex()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun clear(context: Context) { background.launch { runCatching { exchange(context) } } }

    private fun send(context: Context, node: String, kind: String, payload: JSONObject) {
        val data = payload.toString().encodeToByteArray()
        if (data.size <= 100_000) Tasks.await(Wearable.getMessageClient(context).sendMessage(node, "/fit/v1/$kind", data), 4, TimeUnit.SECONDS)
    }

    private suspend fun music(context: Context, token: String, store: WatchStore) {
        val commands = store.rows("music:")
        if (commands.isEmpty()) return
        val future = withContext(Dispatchers.Main) {
            MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        }
        try {
            val player = future.get(4, TimeUnit.SECONDS)
            commands.forEach { row ->
                if (SessionStore(context).read() != token) return
                withContext(Dispatchers.Main) {
                    when (row.json) {
                        "play" -> { player.prepare(); player.play() }
                        "pause" -> player.pause()
                        "next" -> player.seekToNextMediaItem()
                        "prev" -> player.seekToPreviousMediaItem()
                    }
                }
                store.remove(row.key)
            }
            store.put("audio", withContext(Dispatchers.Main) { obj("playing" to player.playWhenReady, "track" to player.mediaMetadata.title?.toString().orEmpty()).toString() })
        } finally { withContext(Dispatchers.Main) { MediaController.releaseFuture(future) } }
    }

    suspend fun exchange(context: Context, node: String? = null, event: JSONObject? = null,
                         selected: String? = null, expected: String? = null, audio: JSONObject? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            val session = SessionStore(context)
            val token = session.read()
            if (expected != null && token != expected) return@withLock
            val repo = token.takeIf { it.isNotBlank() }?.let { WorkoutRepository.get(context, it) }
            val store = repo?.watch
            if (selected != null) store?.put("date", selected)
            if (audio != null) store?.put("audio", audio.toString())
            if (node != null && event == null) repo?.schedule()
            if (event != null && node != null) {
                val status = try { repo?.receiveWatch(event) ?: "rejected" }
                    catch (_: IllegalArgumentException) { "rejected" }
                    catch (_: org.json.JSONException) { "rejected" }
                send(context, node, "ack", obj("id" to event.text("id"), "account" to event.text("account"), "day" to event.optInt("day"), "status" to status))
            }
            if (store != null) runCatching { music(context, token, store) }
            val targets = if (node != null) listOf(node) else Tasks.await(Wearable.getNodeClient(context).connectedNodes, 4, TimeUnit.SECONDS).map { it.id }
            if (targets.isEmpty()) return@withLock
            val date = store?.read("date") ?: java.time.LocalDate.now().toString()
            if (node != null && event == null) repo?.linkWatch(date)
            val plan = repo?.read(date) ?: obj("date" to date)
            val meta = store?.journal?.meta(plan) ?: JSONObject()
            val timer = if (repo == null) null else TimerStore(context, token).read("rest")?.takeIf { it.text("date") == date }
            val player = JSONObject(store?.read("audio") ?: "{}")
            val prefs = context.getSharedPreferences("watch-clock", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val rev = maxOf(now, prefs.getLong("rev", 0) + 1)
            check(prefs.edit().putLong("rev", rev).commit())
            val state = watchState(if (repo == null) "" else localAccountKey(token), plan, meta, rev, now,
                timer, player.optBoolean("playing"), player.text("track"))
            if (session.read() == token) targets.forEach { runCatching { send(context, it, "state", state) } }
        }
    }
}
