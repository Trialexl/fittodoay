package com.fittodoay.watch

import android.app.*
import android.content.*
import android.os.*
import android.util.AtomicFile
import com.google.android.gms.wearable.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

private const val BASE = "/fit/v1/"
internal fun now() = System.currentTimeMillis()

class PhoneListener : WearableListenerService() {
    override fun onMessageReceived(message: MessageEvent) {
        val path = message.path
        if (path != BASE + "state" && path != BASE + "ack") return
        val body = runCatching { JSONObject(message.data.decodeToString()) }.getOrNull() ?: return
        (application as WatchApp).incoming(message.sourceNodeId, path, body)
    }
}

class RestAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        (context.applicationContext as WatchApp).expire { pending.finish() }
    }
}

/** Serialise sensor, UI, alarm and Data Layer writes. Published sessions are never mutated. */
class WatchApp : Application() {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val file by lazy { AtomicFile(File(noBackupFilesDir, "workout.json")) }
    internal val state = MutableStateFlow(Session())
    internal val connected = MutableStateFlow(false)
    internal val failure = MutableStateFlow(false)
    internal val sensor = MutableStateFlow("")
    @Volatile internal var visible = false
    private val pulseService by lazy { Intent(this, PulseService::class.java) }
    private var phone: String? = null
    private var saved = "{}"
    private var scheduled = 0L
    private var signal: ScheduledFuture<*>? = null
    private var hold: PowerManager.WakeLock? = null
    private val retry = mutableMapOf<String, Long>()
    private val alarm by lazy {
        PendingIntent.getBroadcast(this, 1, Intent(this, RestAlarm::class.java), PendingIntent.FLAG_IMMUTABLE)
    }

    override fun onCreate() {
        super.onCreate()
        worker.execute {
            try {
                saved = file.readFully().decodeToString()
                state.value = Session(saved)
                schedule(state.value)
            } catch (_: FileNotFoundException) {
                // First run.
            } catch (_: Exception) { failure.value = true }
        }
        worker.scheduleWithFixedDelay({
            val s = state.value
            if (visible || s.active || s.queue.isNotEmpty()) discover(false)
        }, 0, 10, TimeUnit.SECONDS)
    }

    internal fun hello() = worker.execute { discover(true) }

    private fun discover(force: Boolean) {
        Wearable.getNodeClient(this).connectedNodes.addOnCompleteListener(worker) { result ->
            val nodes = if (result.isSuccessful) result.result.map { it.id } else emptyList()
            if (phone !in nodes) {
                connected.value = false
                phone = null
            }
            if (force || phone == null) nodes.forEach { send(it, "hello", "{}") }
            flush()
        }
    }

    private fun send(node: String, path: String, body: String) {
        Wearable.getMessageClient(this).sendMessage(node, BASE + path, body.encodeToByteArray())
            .addOnFailureListener(worker) {
                if (phone == node) { phone = null; connected.value = false }
            }
    }

    private fun flush() {
        val node = phone ?: return
        val outgoing = state.value.outgoing()
        retry.keys.retainAll(outgoing.map { it.getString("id") }.toSet())
        for (event in outgoing) {
            val id = event.getString("id")
            val time = SystemClock.elapsedRealtime()
            if ((retry[id] ?: 0L) <= time) {
                retry[id] = time + 8000
                send(node, "event", event.toString())
            }
        }
    }

    internal fun incoming(node: String, path: String, body: JSONObject) {
        worker.execute {
            if (path == BASE + "state") {
                if (phone != null && phone != node) return@execute
                if (persist { receive(body) }) {
                    phone = node
                    connected.value = true
                }
            } else if (node == phone) persist { ack(body) }
            flush()
        }
    }

    internal fun change(expected: Session, action: Session.() -> Unit) {
        worker.execute {
            if (expected.scope == state.value.scope && persist(action)) flush()
        }
    }

    private fun persist(action: Session.() -> Unit): Boolean {
        return try {
            val next = Session(saved).apply(action)
            val encoded = next.encode()
            if (encoded == saved) return true
            val stream = file.startWrite()
            try {
                stream.write(encoded.encodeToByteArray())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
            saved = encoded
            val old = state.value
            state.value = next
            failure.value = false
            if (!next.active || old.scope != next.scope) stopService(pulseService)
            schedule(next)
            true
        } catch (_: Exception) { failure.value = true; false }
    }

    private fun schedule(s: Session) {
        val deadline = if (s.active && s.owned) s.until else 0L
        if (scheduled == deadline) return
        scheduled = deadline
        signal?.cancel(false)
        hold?.let { if (it.isHeld) it.release() }
        val manager = getSystemService(AlarmManager::class.java)
        manager.cancel(alarm)
        if (deadline == 0L) return
        val delay = (deadline - now()).coerceAtLeast(0L)
        // Bounded CPU hold for short recoveries; non-exact process-death fallback.
        if (delay in 1..300000L) {
            hold = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fit:recovery").apply {
                    setReferenceCounted(false)
                    acquire(delay + 2000)
                }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, alarm)
        signal = worker.schedule({ expire() }, delay, TimeUnit.MILLISECONDS)
    }

    internal fun expire(done: () -> Unit = {}) {
        worker.execute {
            try {
                val time = now()
                var claimed = false
                if (persist { claimed = claim(time) && time - until < 15000 } && claimed) {
                    @Suppress("DEPRECATION")
                    getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(450, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            } finally { done() }
        }
    }
}
