package com.fittodoay.android

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class WorkoutSyncState(val pending: Int = 0, val syncing: Boolean = false, val error: String? = null, val blocked: Boolean = false)
data class WorkoutSnapshot(val date: String, val plan: JSONObject, val revision: Long)

/** Local data is authoritative. Both the ViewModel and WorkManager use the same serialized outbox. */
class WorkoutRepository private constructor(private val context: Context, private val token: String, private val baseUrl: String, transport: okhttp3.OkHttpClient?) {
    private val store by lazy { OfflineStore(context, token) }
    internal val watch by lazy { WatchStore(context, token) }

    private fun stageSlot(plan: JSONObject, slot: JSONObject): JSONObject {
        val date = plan.getString("date")
        val key = slot.getString("key")
        val exerciseId = key.substringBefore(':').toInt()
        val index = key.substringAfter(':').toInt()
        val queueKey = "set:$date:$key"
        val log = plan.array("logs").find { it.optInt("template_exercise") == exerciseId && it.optInt("set_index") == index }
        val pending = store.queue().find { it.text("key") == queueKey }
        val original = log?.takeUnless { it.optBoolean("queued") } ?: pending?.optJSONObject("original")
        val path = "/api/workouts/logs/" + (original?.optInt("id")?.takeIf { it > 0 }?.let { "$it/" } ?: "")
        if (!slot.getBoolean("done")) {
            if (log == null) return plan
            return if (original == null && pending?.optBoolean("attempted") != true) store.cancel(queueKey, date, plan)
            else store.stage(queueKey, path, "DELETE", date, pending?.getJSONObject("body") ?: log, original, plan)
        }
        val exercise = watchExercises(plan).first { it.getInt("template_exercise_id") == exerciseId }
        val body = setLogPayload(plan.getInt("id"), exercise, index, slot.text("reps"), slot.text("kg"), slot.text("seconds"))
        return store.stage(queueKey, path, if (original == null) "POST" else "PATCH", date, body, original, plan)
    }

    internal suspend fun receiveWatch(event: JSONObject): String = withContext(Dispatchers.IO) {
        val date = event.text("date")
        val status = local.withLock {
            var updated: JSONObject? = null
            val result = watch.transaction {
                val plan = store.plan(date) ?: return@transaction "rejected"
                watch.journal.accept(plan, event) { updated = stageSlot(plan, it) }
            }
            updated?.let { commit(date, it, persist = false) }
            result
        }
        if (status == "ok" && event.text("kind") == "rest" && baseUrl == BuildConfig.SERVER_URL) {
            val timer = TimerStore(context, token)
            if (timer.read("rest")?.text("date") == date && store.plan(date)?.let {
                    watch.journal.meta(it).optJSONObject("handoff")?.text("id") == event.text("id") } == true) timer.watchRest(event)
        }
        if (status != "rejected" && event.text("kind") != "music") schedule()
        status
    }

    internal suspend fun linkWatch(date: String) = local.withLock {
        watch.transaction {
            val plan = store.plan(date) ?: return@transaction
            val meta = watch.journal.meta(plan)
            if (!meta.watchSession && !plan.finishedEarly && workoutProgress(plan).remaining > 0) {
                watch.journal.save(plan, meta.put("linked", true))
            }
        }
    }

    internal suspend fun watchChoice(expected: JSONObject, key: String, useWatch: Boolean) = withContext(Dispatchers.IO) {
        val date = expected.getString("date")
        local.withLock {
            var updated: JSONObject? = null
            watch.transaction {
                val plan = checkNotNull(store.plan(date))
                check(watchScope(plan) == watchScope(expected))
                val journal = watch.journal
                if (key.isEmpty()) {
                    val meta = journal.meta(plan)
                    if (useWatch) meta.put("started", true).put("paired", true)
                    else {
                        val progress = workoutProgress(plan)
                        check(!meta.hasWatchConflict && progress.doneSets > 0 && progress.remaining == 0)
                        meta.put("finish", "normal").put("restUntil", 0L)
                    }
                    journal.save(plan, meta)
                } else if (key.startsWith("reset:")) {
                    val slotKey = key.removePrefix("reset:")
                    val meta = journal.meta(plan)
                    check(substituted(plan, meta, slotKey))
                    val slot = watchSlots(plan).first { it.text("key") == slotKey }
                    updated = stageSlot(plan, slot.put("done", false))
                    meta.child("edits").remove(slotKey)
                    meta.remove("finish")
                    journal.save(plan, meta)
                } else journal.resolve(plan, key, useWatch) { updated = stageSlot(plan, it) }
            }
            updated?.let { commit(date, it, persist = false) }
        }
        schedule()
    }

    private fun held(entry: JSONObject): Boolean {
        if (!entry.text("path").startsWith("/api/workouts/logs/") || entry.text("method") == "DELETE") return false
        val plan = store.plan(entry.text("date")) ?: return false
        val meta = watch.journal.meta(plan)
        // The current log API has no source override: never attribute a substitute to the original exercise.
        val body = entry.getJSONObject("body")
        val key = "${body.optInt("template_exercise")}:${body.optInt("set_index")}"
        return substituted(plan, meta, key) || holdWatchCompletion(meta, workoutProgress(plan).remaining == 0)
    }

    private suspend fun syncFinishes(active: () -> Boolean) {
        for (row in watch.rows("meta:")) {
            if (!active()) return
            if (JSONObject(row.json).text("finish").isBlank()) continue
            val date = row.key.split(':')[1]
            local.withLock {
                val plan = store.plan(date) ?: return@withLock
                val meta = watch.journal.meta(plan)
                if (row.key != "meta:${watchScope(plan)}" || meta.hasWatchConflict || store.queue().any { it.text("date") == date }) return@withLock
                val progress = workoutProgress(plan)
                val result = when {
                    plan.text("status") in finishedStatuses -> plan
                    meta.text("finish") == "early" && progress.canFinish -> remote.changeWorkoutStatus(date, plan.getInt("id"), false)
                    meta.text("finish") == "normal" && progress.remaining == 0 -> normalizePlan(remote.call("/api/workouts/plan/?date=$date", useLocalFallback = false) as JSONObject)
                    else -> { meta.remove("finish"); watch.journal.save(plan, meta); return@withLock }
                }
                if (watchScope(result) != watchScope(plan) || result.text("status") !in finishedStatuses) throw IOException("Статус тренировки ещё не подтверждён")
                commit(date, result)
                meta.remove("finish"); meta.remove("paired"); meta.remove("started")
                watch.journal.save(plan, meta)
            }
        }
    }

    internal suspend fun uploadPulses(active: () -> Boolean) = withContext(Dispatchers.IO) {
        for (row in watch.rows("pending:")) {
            if (!active()) break
            val body = JSONObject(row.json)
            val result = remote.call("/api/workouts/pulse/", "POST", body, useLocalFallback = false) as JSONObject
            if (result.optInt("accepted") != body.getJSONArray("samples").length()) throw IOException("Неполная синхронизация")
            watch.remove(row.key)
        }
    }

    private val local = Mutex()
    private val sending = Mutex()
    private val revisions = ConcurrentHashMap<String, Long>()
    private val mutableState = MutableStateFlow(WorkoutSyncState())
    val state = mutableState.asStateFlow()
    private val mutableSnapshot = MutableStateFlow<WorkoutSnapshot?>(null)
    val snapshot = mutableSnapshot.asStateFlow()
    fun observePending() = flow { emitAll(store.observePending()) }.flowOn(Dispatchers.IO)
    fun observeHistory(start: String, end: String) = flow { emitAll(store.observeHistory(start, end)) }.flowOn(Dispatchers.IO)
    private val remote = Api(baseUrl = baseUrl, transportOverride = transport) { token }
    fun revision(date: String) = revisions[date] ?: 0L
    suspend fun initialize() = withContext(Dispatchers.IO) { local.withLock {
        publish()
    } }
    suspend fun read(date: String): JSONObject? = withContext(Dispatchers.IO) { local.withLock {
        val saved = store.plan(date) ?: run {
            val data = LocalDataStore(context, token)
            val cached = data.snapshot("/api/workouts/plan/?date=$date")
            val generated = if (cached == null && java.time.LocalDate.parse(date) >= java.time.LocalDate.now()) {
                val folders = data.read("/api/programs/folders/")
                val templates = data.read("/api/programs/templates/")
                if (folders != null && templates != null) offlineDailyPlan(java.time.LocalDate.parse(date), folders.rows(), templates.rows()) else null
            } else null
            val plan = (cached?.value as? JSONObject)?.let(::normalizePlan) ?: generated
            plan?.also { store.cache(date, it, cached?.asOf ?: 0) }
        }
        saved?.let { withQueuedChanges(it, store.queue(), date) }
    } }
    private fun publish(error: String? = null, blocked: Boolean = false) {
        val pending = store.queue().size
        mutableState.update { it.copy(pending = pending, error = error, blocked = blocked) }
    }
    private fun commit(date: String, plan: JSONObject, persist: Boolean = true, asOf: Long = System.currentTimeMillis()): WorkoutSnapshot {
        if (persist) store.cache(date, plan, asOf)
        val snapshot = WorkoutSnapshot(date, plan, revision(date) + 1)
        revisions[date] = snapshot.revision
        mutableSnapshot.value = snapshot
        publish()
        return snapshot
    }
    // Serialize the server decision with outbox delivery, edits and remote plan acceptance.
    suspend fun changeStatus(date: String, expectedRevision: Long, planId: Int, resume: Boolean, reason: String) =
        withContext(Dispatchers.IO) { sending.withLock { local.withLock {
            check(store.plan(date)?.let { !watch.journal.meta(it).hasWatchConflict } != false) { "Выберите версию подхода." }
            check(store.queue().isEmpty()) { "Дождитесь синхронизации результатов." }
            check(revision(date) == expectedRevision) { "План изменился. Проверьте чеклист." }
            val updated = remote.changeWorkoutStatus(date, planId, resume, reason)
            val snapshot = commit(date, updated)
            LocalDataStore(context, token).write("/api/workouts/plan/?date=$date", updated)
            snapshot
        } } }

    suspend fun stage(key: String, path: String, method: String, date: String, body: JSONObject, original: JSONObject?, basePlan: JSONObject): WorkoutSnapshot = withContext(Dispatchers.IO) {
        local.withLock {
            val current = store.plan(date) ?: basePlan
            check(!path.startsWith("/api/workouts/logs/") || !current.finishedEarly) { "Сначала возобновите тренировку." }
            val projected = watch.transaction {
                if (path.startsWith("/api/workouts/logs/")) invalidateConfirmation(current)
                store.stage(key, path, method, date, body, original, current)
            }
            val result = commit(date, projected, persist = false)
            schedule()
            result
        }
    }
    private fun invalidateConfirmation(plan: JSONObject) {
        val meta = watch.journal.meta(plan)
        if (meta.remove("finish") != null) watch.journal.save(plan, meta)
    }

    suspend fun undo(log: JSONObject, date: String, basePlan: JSONObject): WorkoutSnapshot = withContext(Dispatchers.IO) {
        local.withLock {
            val key = log.text("queue_key").ifBlank { "set:$date:${log.optInt("template_exercise")}:${log.optInt("set_index")}" }
            val pending = store.queue().firstOrNull { it.text("key") == key }
            val original = if (log.optBoolean("queued")) pending?.optJSONObject("original") else log
            val plan = store.plan(date) ?: basePlan
            check(!plan.finishedEarly) { "Сначала возобновите тренировку." }
            invalidateConfirmation(plan)
            if (original == null && pending?.optBoolean("attempted") != true) {
                commit(date, store.cancel(key, date, plan), persist = false)
            } else {
                val body = pending?.getJSONObject("body") ?: log
                val path = "/api/workouts/logs/" + (original?.optInt("id")?.takeIf { it > 0 }?.let { "$it/" } ?: "")
                val result = commit(date, store.stage(key, path, "DELETE", date, body, original, plan), persist = false)
                schedule(); result
            }
        }
    }
    suspend fun acceptRemote(date: String, expectedRevision: Long, plan: JSONObject, asOf: Long = System.currentTimeMillis()): WorkoutSnapshot? = withContext(Dispatchers.IO) {
        local.withLock {
            if (revision(date) != expectedRevision) null
            else {
                val queue = store.queue()
                commit(date, withQueuedChanges(plan, queue, date), asOf = if (queue.any { it.text("date") == date }) System.currentTimeMillis() else asOf)
            }
        }
    }
    /** No cached GET fallback when resolving an uncertain POST or DELETE. */
    private suspend fun send(entry: JSONObject): JSONObject {
        val body = entry.getJSONObject("body")
        var path = entry.getString("path"); var method = entry.getString("method")
        if (path.startsWith("/api/workouts/logs/")) {
            if (body.optInt("workout_day") <= 0) {
                val resolved = normalizePlan(remote.call("/api/workouts/plan/?date=${entry.text("date")}") as JSONObject)
                val id = resolved.optInt("id")
                if (id <= 0 || resolved.text("date") != entry.text("date")) throw java.io.IOException("Сервер не вернул запрошенный день тренировки")
                local.withLock { store.resolveDay(entry.text("date"), id)?.let { commit(entry.text("date"), it, persist = false) } }
                body.put("workout_day", id)
            }
            if (method == "POST" && entry.optBoolean("attempted") || method == "DELETE" && path == "/api/workouts/logs/") {
                val current = normalizePlan(remote.call("/api/workouts/plan/?date=${entry.text("date")}") as JSONObject)
                val existing = current.array("logs").find { it.optInt("template_exercise") == body.optInt("template_exercise") && it.optInt("set_index") == body.optInt("set_index") }
                if (existing != null) { path = "/api/workouts/logs/${existing.getInt("id")}/"; if (method == "POST") method = "PATCH" }
                else if (method == "DELETE") return JSONObject()
            }
        }
        return try { remote.call(path, method, body) as JSONObject }
        catch (error: ApiException) {
            if (method == "DELETE" && error.status == 404) JSONObject()
            else if (method == "POST" && error.status == 400 && path == "/api/workouts/logs/") {
                val current = normalizePlan(remote.call("/api/workouts/plan/?date=${entry.text("date")}") as JSONObject)
                val existing = current.array("logs").find { it.optInt("template_exercise") == body.optInt("template_exercise") && it.optInt("set_index") == body.optInt("set_index") } ?: throw error
                remote.call("/api/workouts/logs/${existing.getInt("id")}/", "PATCH", body) as JSONObject
            } else throw error
        }
    }
    suspend fun synchronize(accountActive: () -> Boolean) = sending.withLock {
        withContext(Dispatchers.IO) {
            mutableState.update { it.copy(syncing = true, error = null, blocked = false) }
            try {
                while (accountActive()) {
                    val entry = local.withLock {
                        // Apply removals before additions. Otherwise a locally incomplete day can
                        // briefly be complete on the server when an offline replacement is sent.
                        val queue = store.queue()
                        (queue.firstOrNull { it.text("method") == "DELETE" } ?: queue.firstOrNull { !held(it) })
                            ?.also { store.markAttempt(it) }
                    } ?: break
                    val result = send(entry)
                    local.withLock {
                        store.accept(entry, result)?.let { accepted ->
                            val date = entry.text("date")
                            commit(date, accepted, persist = false)
                        }
                    }
                }
                syncFinishes(accountActive)
            } catch (error: IOException) {
                val blocked = error is ApiException && error.status in 400..499 && error.status !in listOf(408, 429)
                publish(if (blocked) error.message else "Изменения сохранены на устройстве. Отправим их при восстановлении соединения.", blocked)
                throw error
            } finally { mutableState.update { it.copy(syncing = false) } }
        }
    }
    fun schedule() {
        // Injected test transports must never schedule production network work.
        if (baseUrl != BuildConfig.SERVER_URL) return
        val request = OneTimeWorkRequestBuilder<WorkoutSyncWorker>()
            .setInputData(workDataOf("account" to localAccountKey(token)))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(3, TimeUnit.SECONDS).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork("workout-outbox-${localAccountKey(token)}", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
    companion object {
        private val instances = ConcurrentHashMap<String, WorkoutRepository>()
        fun get(context: Context, token: String, baseUrl: String = BuildConfig.SERVER_URL, transport: okhttp3.OkHttpClient? = null): WorkoutRepository =
            instances.getOrPut("$baseUrl:${localAccountKey(token)}") { WorkoutRepository(context.applicationContext, token, baseUrl, transport) }
    }
}

class WorkoutSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val token = SessionStore(applicationContext).read()
        if (token.isEmpty() || localAccountKey(token) != inputData.getString("account")) return Result.success()
        val repository = WorkoutRepository.get(applicationContext, token)
        return try {
            val active = { SessionStore(applicationContext).read() == token }
            val pulse = runCatching { repository.uploadPulses(active) }
            repository.synchronize(active)
            if (pulse.isFailure) Result.retry() else Result.success()
        } catch (error: IOException) {
            if (repository.state.value.blocked) Result.failure() else Result.retry()
        }
    }
}
