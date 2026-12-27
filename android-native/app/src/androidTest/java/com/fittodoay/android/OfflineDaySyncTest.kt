package com.fittodoay.android

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.mockwebserver.*
import okhttp3.tls.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** Fresh account-isolated Room data and local TLS only; no real training writes. */
class OfflineDaySyncTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val date = LocalDate.now().toString()
    private val token = "offline-new-day:${UUID.randomUUID()}"
    private lateinit var server: MockWebServer
    private lateinit var repo: WorkoutRepository
    private lateinit var store: OfflineStore
    private val logs = CopyOnWriteArrayList<JSONObject>()
    private val methods = CopyOnWriteArrayList<String>()
    private var loseAck = false
    private fun response(value: Any) = MockResponse().setHeader("Content-Type", "application/json").setBody(value.toString())
    @Before fun prepare() = runBlocking(Dispatchers.IO) {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply {
            useHttps(tls.sslSocketFactory(), false)
            dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    methods += request.method.orEmpty()
                    if (request.method == "GET") return response(obj("id" to 88, "date" to date, "status" to if (logs.isEmpty()) "pending" else "completed", "folders" to JSONArray(), "set_logs" to JSONArray(logs)))
                    val body = JSONObject(request.body.readUtf8())
                    assertEquals("A provisional ID must never reach the server", 88, body.getInt("workout_day"))
                    val result = JSONObject(body.toString()).put("id", if (request.method == "PATCH") 101 else 101 + logs.size)
                    if (request.method == "PATCH") logs.clear()
                    logs += result
                    if (loseAck) { loseAck = false; return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
                    return response(result)
                }
            }; start()
        }
        val client = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).retryOnConnectionFailure(false).sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).callTimeout(3, java.util.concurrent.TimeUnit.SECONDS).build()
        repo = WorkoutRepository.get(context, token, server.url("/").toString().trimEnd('/'), client)
        store = OfflineStore(context, token)
        LocalDataStore(context, token).apply {
            write("/api/programs/folders/", JSONArray().put(obj("id" to 1, "name" to "QA")))
            write("/api/programs/templates/", JSONArray().put(obj("id" to 2, "folder" to 1, "name" to "День", "schedule_type" to "weekly",
                "template_exercises" to JSONArray().put(obj("id" to 3, "exercise" to obj("id" to "press", "name" to "Жим", "default_sets" to 2, "default_reps" to 10))))))
        }
        Unit
    }
    @Test fun pairedCompletionNeedsConfirmationAndReplaysOnlyOnce() = runBlocking(Dispatchers.IO) {
        val plan = JSONObject("""{"id":88,"date":"$date","folders":[{"templates":[{"exercises":[{"template_exercise_id":7,"source":{"id":"a","name":"A"},"defaults":{"reps":9},"sets":[{"set_index":1}]}]}]}]}""")
        store.cache(date, plan)
        val before = watchSlots(plan).single()
        fun event(kind: String) = obj("id" to UUID.randomUUID().toString(), "date" to date, "account" to localAccountKey(token), "day" to 88, "kind" to kind)
        val set = event("set").put("before", before).put("after", JSONObject(before.toString()).put("done", true)).put("restUntil", 0).put("restTotal", 0)
        assertEquals("ok", repo.receiveWatch(set))
        assertEquals("ok", repo.receiveWatch(set))
        assertEquals(1, store.queue().size)
        repo.synchronize { true }
        assertTrue(logs.isEmpty())
        assertEquals("ok", repo.receiveWatch(event("finish").put("early", false)))
        repo.synchronize { true }
        assertEquals(1, logs.size)
        assertTrue(store.queue().isEmpty())
    }

    @After fun cleanup() { if (::server.isInitialized) server.shutdown() }
    private suspend fun stage(index: Int, reps: Int = 10) {
        val plan = repo.read(date)!!
        repo.stage("set:$date:3:$index", "/api/workouts/logs/", "POST", date,
            obj("workout_day" to plan.optInt("id"), "template_exercise" to 3, "set_index" to index, "actual_reps" to reps), null, plan)
    }
    @Test fun newDateUsesSavedProgramAndOldDatesAreNotFabricated() = runBlocking {
        val local = repo.read(date)!!
        assertTrue(local.optBoolean("offline_generated")); assertEquals(0, local.getInt("id"))
        assertEquals(2, local.array("folders").single().array("templates").single().array("exercises").single().array("sets").size)
        assertNull(repo.read(LocalDate.now().minusDays(1).toString()))
        assertTrue(methods.isEmpty())
        assertNotNull(withContext(Dispatchers.IO) { OfflineStore(context, token).plan(date) })
    }
    @Test fun reconnectResolvesDayOnceAndUploadsAllDurableSets() = runBlocking {
        stage(1); stage(2)
        repo.synchronize { true }
        assertEquals(listOf("GET", "POST", "POST"), methods.toList())
        assertEquals(88, repo.read(date)!!.getInt("id")); assertFalse(repo.read(date)!!.optBoolean("offline_generated"))
        assertEquals(2, repo.read(date)!!.array("logs").size)
        assertTrue(withContext(Dispatchers.IO) { store.queue().isEmpty() })
    }
    @Test fun legacyCachedResponseImportsWithoutChangingTheRevision() = runBlocking(Dispatchers.IO) {
        val generated = repo.read(date)!!
        val other = LocalDate.now().minusDays(2).toString()
        LocalDataStore(context, token).write("/api/workouts/plan/?date=$other", obj("id" to 77, "date" to other,
            "plan_snapshot" to obj("folders" to generated.optJSONArray("folders")), "set_logs" to JSONArray()))
        assertEquals(0L, repo.revision(other))
        val imported = repo.read(other)!!
        assertEquals(77, imported.getInt("id")); assertTrue(imported.array("folders").isNotEmpty())
        assertEquals(0L, repo.revision(other)); assertNotNull(store.plan(other))
    }
    @Test fun restoredTimerLoadsItsSavedDateWithoutInternet() = runBlocking(Dispatchers.IO) {
        val original = SessionStore(context).read()
        val marker = JSONObject(java.io.File(context.filesDir, "qa-account.json").readText())
        check(marker.text("purpose") == "android-native-qa" && marker.text("session_digest") == localAccountKey(original))
        val other = LocalDate.now().minusDays(1).toString()
        val saved = JSONObject(repo.read(date)!!.toString()).put("date", other).put("id", 77).put("offline_generated", false)
        store.cache(other, saved)
        TimerStore(context, token).save("rest", System.currentTimeMillis() + 600_000,
            obj("date" to other, "plan_id" to 77, "duration" to 600, "pending" to obj("date" to other, "plan_id" to 77)))
        val models = androidx.lifecycle.ViewModelStore()
        SessionStore(context).write(token)
        try {
            val model = withContext(Dispatchers.Main) { AppModel(context.applicationContext as android.app.Application, server.url("/").toString().trimEnd('/'), { false }).also { models.put("offline-timer", it) } }
            withTimeout(10_000) {
                while (!withContext(Dispatchers.Main) { !model.refreshing && model.date == other && model.plan.text("date") == other }) delay(20)
            }
            assertEquals(77, model.plan.getInt("id")); assertTrue(model.workoutTimerActive)
            assertTrue(model.plan.array("folders").isNotEmpty()); assertTrue(methods.isEmpty())
        } finally {
            withContext(Dispatchers.Main) { models.clear() }
            TimerStore(context, token).clear("rest", dismissSignal = true)
            SessionStore(context).write(original)
        }
    }
    @Test fun lostAckAndANewerLocalEditDoNotCreateADuplicateSet() = runBlocking {
        stage(1); loseAck = true
        try { repo.synchronize { true }; fail("Lost acknowledgement must keep the outbox") } catch (_: java.io.IOException) { }
        stage(1, 12)
        repo.synchronize { true }
        assertEquals(1, methods.count { it == "POST" }); assertEquals(1, methods.count { it == "PATCH" })
        assertEquals(12, logs.single().getInt("actual_reps"))
        assertEquals(12, repo.read(date)!!.array("logs").single().getInt("actual_reps"))
        assertTrue(withContext(Dispatchers.IO) { store.queue().isEmpty() })
    }
}
