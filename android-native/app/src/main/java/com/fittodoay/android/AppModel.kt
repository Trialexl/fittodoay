package com.fittodoay.android

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate

enum class Screen(val title: String) {
    Workout("Чеклист"), Programs("Программы"), Analytics("Аналитика"),
    Technique("Техника"), Assistant("Помощник"), Social("Сообщество"), Settings("Настройки")
}

internal fun Screen.parentDestination() = if (this == Screen.Technique) Screen.Assistant else this
internal fun Screen.backDestination() = if (this == Screen.Technique) Screen.Assistant else Screen.Workout
internal val mainDestinations = Screen.entries.filter { it != Screen.Settings && it.parentDestination() == it }

class AppModel @JvmOverloads constructor(application: Application, private val baseUrl: String = BuildConfig.SERVER_URL, private val networkOverride: (() -> Boolean)? = null, private val transportOverride: okhttp3.OkHttpClient? = null) : AndroidViewModel(application) {
    private val session = SessionStore(application)
    var token by mutableStateOf(session.read()); private set
    // Kept in memory across rotation, never in saved instance state or preferences.
    var authPasswordDraft by mutableStateOf("")
    val api = Api(baseUrl = baseUrl, transportOverride = transportOverride, storage = { if (token.isEmpty()) null else localData() }, networkAvailable = ::isOnline,
        onLocalRead = { usingLocalData = true }) { token }
    val audio = AudioController(application)
    private val connectivity = application.getSystemService(android.net.ConnectivityManager::class.java)
    private val networkCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: android.net.Network, capabilities: android.net.NetworkCapabilities) {
            if (capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) viewModelScope.launch {
                if (token.isNotEmpty()) requestWorkoutSync(0)
                if (token.isNotEmpty()) synchronizeLocalData()
            }
        }
    }
    var screen by mutableStateOf(Screen.Workout)
    var focusBodyWeight by mutableStateOf(false)
    private val operations = mutableStateMapOf<String, String>()
    private val operationJobs = mutableMapOf<String, Job>()
    val busy get() = operations.containsKey(screen.name)
    val anyBusy get() = operations.isNotEmpty()
    val chatBusy get() = operations.containsKey("chat")
    val catalogLoading get() = operations.containsKey("catalog")
    val catalogWriting get() = operations.containsKey("catalog-write")
    var usingLocalData by mutableStateOf(false); private set
    var draftLoading by mutableStateOf(false); private set
    private var draftJob: Job? = null
    private var archiveJob: Job? = null
    private fun drafts() = LocalDrafts.get(getApplication(), token)
    fun flushDrafts() { if (token.isNotEmpty()) drafts().flushInBackground() }
    private fun bindLocalServices() {
        draftJob?.cancel(); archiveJob?.cancel()
        val account = token
        if (account.isEmpty()) return
        val draft = drafts()
        draftLoading = true
        draftJob = viewModelScope.launch {
            try { draft.awaitReady() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (token == account) error = "Не удалось открыть сохранённые черновики." }
            finally { if (token == account) draftLoading = false }
            draft.error.collect { if (token == account && it != null) error = it }
        }
        if (baseUrl != BuildConfig.SERVER_URL) return
        archiveJob = viewModelScope.launch {
            androidx.work.WorkManager.getInstance(getApplication()).getWorkInfosForUniqueWorkFlow(ArchiveSync.name(account)).collect { infos ->
                if (token != account) return@collect
                val active = infos.firstOrNull { !it.state.isFinished }
                localSyncing = active != null
                if (active != null) {
                    localSyncMessage = when (active.state) {
                        androidx.work.WorkInfo.State.RUNNING -> active.progress.getString("stage") ?: "Обновляем локальную копию"
                        else -> if (active.runAttemptCount > 0) "Соединение прервалось. Продолжим сохранение автоматически." else "Локальная копия ожидает подключения"
                    }
                } else {
                    // Finished WorkInfo rows have no chronological ordering guarantee.
                    // The archive stores the last actual outcome and its timestamp.
                    val saved = withContext(Dispatchers.IO) { LocalDataStore(getApplication(), account).read("local:sync") as? JSONObject }
                    if (token == account) {
                        if (saved != null) {
                            localSyncResult = saved
                            localSyncMessage = if (saved.optBoolean("complete")) "Локальная копия обновлена" else "Сохранены доступные данные. Не удалось загрузить файлов или разделов: ${saved.array("failures").size}"
                        } else if (infos.isNotEmpty()) localSyncMessage = "Сохранение локальной копии приостановлено"
                    }
                }
            }
        }
    }
    private suspend fun readLocal(key: String): Any? { val account = token; return withContext(Dispatchers.IO) { LocalDataStore(getApplication(), account).read(key) } }
    private suspend fun writeLocal(key: String, value: Any) { val account = token; withContext(Dispatchers.IO) { LocalDataStore(getApplication(), account).write(key, value) } }
    private suspend fun removeLocal(key: String) { val account = token; withContext(Dispatchers.IO) { LocalDataStore(getApplication(), account).remove(key) } }
    var refreshing by mutableStateOf(false); private set
    var workoutSaving by mutableIntStateOf(0); private set
    var workoutSync by mutableStateOf(WorkoutSyncState()); private set
    private var refreshJob: Job? = null
    private var refreshGeneration = 0L
    private var analyticsShownRange = ""
    private var analyticsShownGranularity = ""
    private var repositoryJob: Job? = null
    private var workoutSyncJob: Job? = null
    private val savingKeys = mutableSetOf<String>()
    private fun repository() = WorkoutRepository.get(getApplication(), token, baseUrl, transportOverride)
    fun calendarHistory(start: String, end: String) = repository().observeHistory(start, end)
    suspend fun savedDailyLoads(start: String, end: String): StoredResponse? {
        val account = token
        val saved = withContext(Dispatchers.IO) { LocalDataStore(getApplication(), account).snapshot("/api/analytics/days/?start=$start&end=$end") }
        if (token != account) throw CancellationException("Account changed")
        return saved
    }
    private var watchDay by mutableStateOf("")
    private var watchData by mutableStateOf(JSONObject())
    private var samples by mutableStateOf<List<JSONObject>>(emptyList())
    internal val watchMeta get() = if (watchDay == watchScope(plan) && date == plan.text("date")) watchData else JSONObject()
    internal val pulseHistory get() = if (watchDay == watchScope(plan) && date == plan.text("date")) samples else emptyList()

    internal fun chooseWatch(key: String, useWatch: Boolean) {
        val current = plan
        val repo = repository()
        run("watch-choice") { repo.watchChoice(current, key, useWatch); requestWorkoutSync(0) }
    }

    private suspend fun observeWatch(repo: WorkoutRepository, account: String) = coroutineScope {
        launch {
            snapshotFlow { plan.takeIf { it.optInt("id") > 0 && date == it.text("date") }?.let(::watchScope) }.collectLatest { scope ->
                watchDay = ""; samples = emptyList(); watchData = JSONObject()
                if (scope == null) return@collectLatest
                val current = plan
                watchDay = scope
                val store = withContext(Dispatchers.IO) { repo.watch }
                coroutineScope {
                launch {
                    store.observe(scope).collect { meta ->
                        if (account != token || watchDay != scope) return@collect
                        val handoff = meta.optJSONObject("handoff")
                        if (restPending != null && handoff != null && handoff.text("id") != watchData.optJSONObject("handoff")?.text("id")) {
                            val adjusted = handOffRest(obj("pending" to restPending), handoff)
                            if (adjusted != null && (watchData.length() > 0 || timers().read("rest")?.optBoolean("watchSilent") == true)) {
                                restEnd = adjusted.optLong("end_at"); restDuration = adjusted.optInt("duration"); restAutoAttempted = false
                            }
                        }
                        watchData = meta
                        val history = withContext(Dispatchers.IO) { store.history(scope) }
                        if (account == token && watchDay == scope) samples = history
                    }
                }
                if (isOnline()) try {
                    val response = api.call("/api/workouts/pulse/?date=${current.text("date")}", useLocalFallback = false) as JSONObject
                    val history = withContext(Dispatchers.IO) {
                        store.importHistory(current, response.array("samples")); store.history(scope)
                    }
                    if (account == token && watchDay == scope) samples = history
                } catch (e: CancellationException) { throw e } catch (_: Exception) { /* private local copy remains available */ }
                }
            }
        }
        if (baseUrl == BuildConfig.SERVER_URL) launch {
            snapshotFlow { listOf(plan, date, restUntil, restPending, executionUntil, audio.playing, audio.title,
                watchData.optBoolean("started"), watchData.optBoolean("paired"), watchData.text("finish"), watchData.hasWatchConflict) }
                .collectLatest {
                    if (date != plan.text("date") || plan.optInt("id") <= 0) return@collectLatest
                    delay(100)
                    try { WatchLink.exchange(getApplication(), selected = date, expected = account,
                        audio = obj("playing" to audio.playing, "track" to audio.title)) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { /* reconnect /hello resends current state */ }
                }
        }
    }

    private fun bindRepository() {
        repositoryJob?.cancel()
        bindLocalServices()
        val account = token
        if (account.isEmpty()) return
        val repo = repository()
        repositoryJob = viewModelScope.launch {
            launch { observeWatch(repo, account) }
            launch {
                var hadPending = false
                repo.state.collect { state ->
                    if (token != account) return@collect
                    workoutSync = state
                    pendingCount = state.pending
                    // This includes WorkManager acknowledgements while Community is open.
                    if (state.pending > 0) hadPending = true
                    if (hadPending && !state.syncing && state.pending == 0 && state.error == null) {
                        hadPending = false
                        invalidateWorkoutFeed()
                    }
                }
            }
            launch { repo.observePending().collect { count -> if (token == account) pendingCount = count } }
            launch { repo.snapshot.collect { snapshot -> if (token == account && snapshot != null) {
                if (date == snapshot.date && repo.revision(snapshot.date) == snapshot.revision) plan = snapshot.plan
                snapshot.plan.optJSONObject("weigh_in")?.takeUnless { it.isNull("weight_kg") }?.let { value ->
                    weights = analyticsWeightRows(weights.filterNot { it.text("date") == snapshot.date } + JSONObject(value.toString()).put("date", snapshot.date), range)
                }
            } } }
            repo.initialize()
            repo.schedule()
        }
    }
    fun retryWorkoutSync() { repository().schedule(); requestWorkoutSync(0) }
    private fun requestWorkoutSync(waitMs: Long = 600) {
        if (token.isEmpty() || workoutSyncJob?.isActive == true || !isOnline()) return
        val account = token; val repo = repository()
        workoutSyncJob = viewModelScope.launch {
            try { delay(waitMs); repo.synchronize { token == account } }
            catch (_: IOException) { /* WorkManager owns persisted retries; the repository exposes the failure. */ }
            finally { workoutSyncJob = null }
        }
    }
    var error by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var folders by mutableStateOf<List<JSONObject>>(emptyList())
    var templates by mutableStateOf<List<JSONObject>>(emptyList())
    var catalog by mutableStateOf<List<JSONObject>>(emptyList())
    var customExercises by mutableStateOf<List<JSONObject>>(emptyList())
    var catalogFacets by mutableStateOf(JSONObject())
    var profile by mutableStateOf(JSONObject())
    var preferences by mutableStateOf(JSONObject())
    var plan by mutableStateOf(JSONObject())
    private var selectedDate by mutableStateOf(LocalDate.now().toString())
    var date: String
        get() = selectedDate
        set(value) { if (selectedDate != value) closeWorkoutWidget(); selectedDate = value }
    var reviews by mutableStateOf<List<JSONObject>>(emptyList())
    var tracks by mutableStateOf<List<JSONObject>>(emptyList())
    var days by mutableStateOf<List<JSONObject>>(emptyList())
    var weights by mutableStateOf<List<JSONObject>>(emptyList())
    var exerciseStats by mutableStateOf<List<JSONObject>>(emptyList())
    var trends by mutableStateOf(JSONObject())
    var range by mutableStateOf("month")
    var granularity by mutableStateOf("day")
    var threadId by mutableStateOf<Int?>(null)
    var chatProgram by mutableStateOf<Int?>(null)
    var messages by mutableStateOf<List<JSONObject>>(emptyList())
    var chatThreads by mutableStateOf<List<JSONObject>>(emptyList())
    var chatReferences by mutableStateOf<List<JSONObject>>(emptyList())
    val socialOverlay = mutableStateOf("")
    private val socialPages = mutableStateMapOf<String, SocialPage>()
    fun socialList(key: String) = socialPages[key] ?: SocialPage()
    var socialQuery by mutableStateOf(""); private set
    var socialFriend by mutableStateOf<JSONObject?>(null); private set
    var socialUnreadCount by mutableIntStateOf(0); private set
    var socialProfile by mutableStateOf(JSONObject()); private set
    var socialPrivacy by mutableStateOf(JSONObject()); private set
    var socialWorkout by mutableStateOf<JSONObject?>(null); private set
    var publicationPreview by mutableStateOf<JSONObject?>(null); private set
    var publicationDate by mutableStateOf(""); private set
    var publicationLoading by mutableStateOf(false); private set
    var publicationRevision = 0L
    internal val postPhotoRevision = mutableStateMapOf<Int, Long>()
    val socialDrafts = mutableStateMapOf<Int, String>()
    private var socialRevision = 0L
    private var searchRevision = 0L
    private var searchJob: Job? = null
    var socialSearching by mutableStateOf(false); private set
    var avatarRevision by mutableStateOf(0L); private set
    private var reviewStart: Int? = null
    private var reviewDate: String? = null
    private var reviewDraft = ""
    var chatMode by mutableStateOf("program_edit")
    var preview by mutableStateOf<JSONObject?>(null)
    var restPending by mutableStateOf<JSONObject?>(null); private set
    var timerCollapsed by mutableStateOf(false); private set
    private var restAutoAttempted = false
    val workoutTimerActive get() = restPending != null || restUntil > 0 || executionUntil > 0
    private var timerGeneration = 0L
    private var timerChanging = false
    private var executionPending by mutableStateOf<JSONObject?>(null)
    private fun timerWrite(action: (TimerStore) -> Unit, applied: () -> Unit = {}) {
        if (token.isEmpty()) return
        val account = token; val generation = timerGeneration
        workoutSaving++
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                writeTimer(timerLocks.getOrPut(localAccountKey(account)) { Mutex() }) {
                    action(TimerStore(getApplication(), account))
                }
                if (token == account && generation == timerGeneration) applied()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (token == account) { timerChanging = false; error = "Не удалось сохранить таймер. Повторите действие." } }
            finally { workoutSaving-- }
        }
    }
    private var restEnd by mutableLongStateOf(0L)
    private fun timers() = TimerStore(getApplication(), token)
    var restUntil: Long
        get() = restEnd
        set(value) {
            restEnd = value
            if (value == 0L) { restPending = null; timerCollapsed = false }
            val state = obj("duration" to restDuration, "plan_id" to plan.optInt("id"), "date" to date)
            timerWrite({ if (value == 0L) it.clear("rest") else it.save("rest", value, state) })
        }
    var restDuration by mutableStateOf(60)
    private var executionEnd by mutableLongStateOf(0L)
    var executionUntil: Long
        get() = executionEnd
        set(value) { executionEnd = value; if (value == 0L) { executionPending = null; timerWrite({ it.clear("execution") }) } }
    var executionDone: (() -> Unit)? = null
    var recommendations by mutableStateOf<List<JSONObject>>(emptyList())
    var pendingCount by mutableIntStateOf(0)
    private fun offline() = OfflineStore(getApplication(), token)
    private fun localData() = LocalDataStore(getApplication(), token)
    private fun isOnline(): Boolean = networkOverride?.invoke() ?: (connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
    var localSyncing by mutableStateOf(false); private set
    var localSyncMessage by mutableStateOf(""); private set
    var localSyncResult by mutableStateOf(JSONObject()); private set
    init {
        connectivity.registerDefaultNetworkCallback(networkCallback)
        if (token.isNotEmpty()) {
            val account = token
            workoutSaving++
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val initialDate = date
                try {
                    val restored = withContext(Dispatchers.IO) { timerLocks.getOrPut(localAccountKey(account)) { Mutex() }.withLock {
                        val store = TimerStore(getApplication(), account)
                        listOf("rest", "execution").associateWith { kind -> store.read(kind)?.takeUnless { state ->
                            (state.optLong("end_at") > 0 && state.optLong("end_at") < System.currentTimeMillis() - 12 * 3600_000L).also { if (it) store.clear(kind) }
                        } }
                    } }
                    if (token == account) restored.forEach { (kind, state) -> if (state != null) {
                        date = state.text("date", date)
                        if (kind == "rest") { restEnd = state.optLong("end_at"); restDuration = state.optInt("duration", 60); restPending = state.optJSONObject("pending") }
                        else { executionEnd = state.optLong("end_at"); executionPending = state }
                        timerCollapsed = state.optBoolean("collapsed")
                    } }
                    if (token == account && date != initialDate) refresh()
                } finally { workoutSaving-- }
            }
            bindRepository()
            refresh()
        }
        viewModelScope.launch {
            while (true) { kotlinx.coroutines.delay(250); advanceWorkoutTimer() }
        }
    }
    var techniqueSelection by mutableStateOf<UploadFile?>(null)
    private fun discardSelection() { techniqueSelection?.file?.delete(); techniqueSelection = null }
    override fun onCleared() { searchJob?.cancel(); discardSelection(); refreshJob?.cancel(); repositoryJob?.cancel(); workoutSyncJob?.cancel(); draftJob?.cancel(); archiveJob?.cancel(); flushDrafts(); connectivity.unregisterNetworkCallback(networkCallback); audio.release(); super.onCleared() }

    fun run(area: String = screen.name, block: suspend () -> Unit) {
        if (operations.containsKey(area)) return
        val account = token
        if (area == screen.name) { refreshGeneration++; refreshJob?.cancel(); refreshing = false }
        val ticket = java.util.UUID.randomUUID().toString()
        operations[area] = ticket; error = null; notice = null
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try { block() }
            catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (BuildConfig.DEBUG) android.util.Log.w("fitTODOay", "Operation failed: ${e.javaClass.simpleName}", e)
                if (account.isNotEmpty() && account != token) return@launch
                if (e is ApiException && e.status == 401) logout()
                error = when (e) {
                    is ApiException -> e.message
                    is LocalDataUnavailableException -> e.message
                    is IOException -> "Не удалось подключиться к серверу. Проверьте интернет и повторите."
                    else -> e.message ?: "Не удалось выполнить действие"
                }
            } finally { operationJobs.remove(ticket); if (operations[area] == ticket) operations.remove(area); if (token.isNotEmpty()) synchronizeLocalData() }
        }
        operationJobs[ticket] = job
        job.start()
    }

    fun auth(email: String, password: String, registration: JSONObject? = null) = run {
        val body = obj("email" to email.trim(), "password" to password)
        registration?.let { body.put("profile", it) }
        val result = api.call("/api/auth/${if (registration == null) "login" else "register"}/", "POST", body) as JSONObject
        val newToken = result.getString("token")
        session.write(newToken); token = newToken; audio.accountChanged()
        result.optJSONObject("user")?.optInt("id")?.takeIf { it > 0 }?.let {
            writeLocal("local:social-account", obj("user_id" to it))
        }
        authPasswordDraft = ""
        bindRepository()
        restoreLocalData()
        load()
    }
    fun logout() {
        presetsOpen = false
        discardSelection()
        closeWorkoutWidget()
        operationJobs.values.toList().forEach { it.cancel() }; operationJobs.clear()
        operations.clear()
        refreshGeneration++; refreshJob?.cancel(); refreshing = false
        repositoryJob?.cancel(); workoutSyncJob?.cancel(); workoutSync = WorkoutSyncState()
        focusBodyWeight = false
        authPasswordDraft = ""
        flushDrafts(); pauseLocalSync(); draftJob?.cancel(); archiveJob?.cancel(); draftLoading = false; usingLocalData = false; localSyncResult = JSONObject()
        timerGeneration++; timerChanging = false
        timerWrite({ it.clear("rest", dismissSignal = true); it.clear("execution", dismissSignal = true) })
        audio.stop(); pendingCount = 0
        watchDay = ""; samples = emptyList(); watchData = JSONObject()
        session.write(""); token = ""; plan = JSONObject(); folders = emptyList(); templates = emptyList()
        if (baseUrl == BuildConfig.SERVER_URL) WatchLink.clear(getApplication())
        catalog = emptyList(); customExercises = emptyList(); catalogFacets = JSONObject(); recommendations = emptyList()
        reviewDraft = ""; reviewDate = null; reviewStart = null; chatMode = "program_edit"
        messages = emptyList(); chatThreads = emptyList(); chatReferences = emptyList(); threadId = null; chatProgram = null; preview = null
        searchJob?.cancel(); socialSearching = false; socialQuery = ""; searchRevision++; socialRevision++
        socialOverlay.value = ""
        clearMotivation()
        socialPages.clear(); socialDrafts.clear(); socialFriend = null; socialUnreadCount = 0
        socialProfile = JSONObject(); socialPrivacy = JSONObject(); socialWorkout = null; avatarRevision = 0
        closePublication()
        postPhotoRevision.clear()
        profile = JSONObject(); preferences = JSONObject(); tracks = emptyList(); reviews = emptyList()
        days = emptyList(); weights = emptyList(); exerciseStats = emptyList(); trends = JSONObject()
        restUntil = 0; executionUntil = 0; executionDone = null; audio.accountChanged()
    }
    var presetsOpen by mutableStateOf(false)
    internal val copyingPreset get() = operations.containsKey("preset-copy")
    internal fun presetsOnline() = isOnline()
    fun openPresets() {
        presetsOpen = true
        if (screen != Screen.Programs) navigate(Screen.Programs)
    }
    fun navigate(to: Screen) {
        if (to != Screen.Programs) presetsOpen = false
        screen = to; refresh()
    }
    fun refresh() {
        if (token.isEmpty()) return
        if (screen == Screen.Analytics) {
            val periodKey = "$range:${LocalDate.now()}"
            if (analyticsShownRange != periodKey) {
                days = emptyList(); weights = emptyList(); exerciseStats = emptyList(); trends = JSONObject()
                analyticsShownRange = periodKey
            }
            if (analyticsShownGranularity != granularity) { trends = JSONObject(); analyticsShownGranularity = granularity }
        }
        if (screen == Screen.Social && socialOnline) loadMotivation()
        if (screen == Screen.Workout && plan.text("date") != date) plan = JSONObject()
        val generation = ++refreshGeneration
        val target = screen; val requestedDate = date; val account = token
        refreshJob?.cancel()
        refreshing = true; usingLocalData = false; error = null
        refreshJob = viewModelScope.launch {
            try { restoreLocalData(); load(target, requestedDate, generation) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (generation == refreshGeneration && token == account) {
                if (e is ApiException && e.status == 401) logout()
                else error = e.message ?: "Не удалось обновить данные. Сохранённые результаты доступны на устройстве."
            } }
            finally { if (generation == refreshGeneration) refreshing = false }
        }
    }
    private suspend fun restoreLocalData() {
        val account = token; val target = screen; val requestedDate = date
        if (account.isEmpty()) return
        val repo = repository(); val revision = repo.revision(requestedDate)
        val cache = withContext(Dispatchers.IO) {
            val store = LocalDataStore(getApplication(), account)
            mutableMapOf<String, Any?>(
                "preferences" to store.read("/api/profile/preferences/"), "profile" to store.read("/api/profile/"),
                "folders" to store.read("/api/programs/folders/"), "templates" to store.read("/api/programs/templates/"),
                "preview" to store.read("local:preview"), "sync" to store.read("local:sync")
            ).apply { when (target) {
                Screen.Workout -> put("plan", repo.read(requestedDate))
                Screen.Analytics -> {
                    val period = analyticsRangeQuery(range)
                    put("days", store.read("/api/analytics/days/?$period")); put("weights", store.read("/api/analytics/body-weight/?$period"))
                    put("queue", OfflineStore(getApplication(), account).queue())
                    put("stats", store.read("/api/analytics/exercises/?$period")); put("trends", store.read("/api/analytics/program-trends/?range=$range&granularity=$granularity"))
                }
                Screen.Technique -> put("reviews", store.read("/api/technique-reviews/"))
                Screen.Social -> Unit
                else -> Unit
            } }
        }
        if (token != account || screen != target || date != requestedDate) return
        (cache["preferences"] as? JSONObject)?.let { preferences = it }; (cache["profile"] as? JSONObject)?.let { profile = it }
        cache["folders"]?.let { folders = it.rows() }; cache["templates"]?.let { templates = it.rows() }
        (cache["preview"] as? JSONObject)?.let { preview = it }; (cache["sync"] as? JSONObject)?.let { localSyncResult = it }
        if (repo.revision(requestedDate) == revision) (cache["plan"] as? JSONObject)?.let { plan = it; usingLocalData = true }
        cache["days"]?.let { days = it.rows() }
        @Suppress("UNCHECKED_CAST")
        val cachedQueue = cache["queue"] as? List<JSONObject> ?: emptyList()
        cache["weights"]?.let { weights = analyticsWeightRows(withQueuedWeights(it.rows(), cachedQueue), range) }
        cache["stats"]?.let { exerciseStats = it.rows() }
        (cache["trends"] as? JSONObject)?.let { trends = it }; cache["reviews"]?.let { reviews = it.rows() }
        repo.initialize()
    }
    fun pauseLocalSync() {
        if (token.isNotEmpty() && baseUrl == BuildConfig.SERVER_URL) ArchiveSync.cancel(getApplication(), token)
        localSyncing = false; localSyncMessage = "Сохранение локальной копии приостановлено"
    }
    fun synchronizeLocalData(force: Boolean = false) {
        if (force && !isOnline()) localSyncMessage = "Локальная копия ожидает подключения"
        if (token.isEmpty() || baseUrl != BuildConfig.SERVER_URL) return
        val account = token
        viewModelScope.launch {
            try { ArchiveSync.schedule(getApplication(), account, force) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (token == account) localSyncMessage = "Не удалось запланировать локальную копию. Повторите действие." }
        }
    }
    suspend fun imageOnDevice(url: String): Any? {
        if (token.isEmpty()) return null
        val media = LocalMediaStore(getApplication(), token)
        media.existing(url)?.let { return it }
        if (!isOnline()) return null
        return try { media.image(url) } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        }
    }
    private fun requireSocialOnline() = require(isOnline()) { "Сообщество доступно только при подключении к интернету." }
    val socialOnline get() = isOnline()
    fun socialAvatarUrl(path: String): String = if (path.startsWith("https://")) path else baseUrl.trimEnd('/') + "/" + path.trimStart('/')
    private suspend fun socialGet(path: String) = api.call(path, useLocalFallback = false) as JSONObject
    fun socialBusy(key: String) = operations.containsKey("social-$key")
    internal var motivation by mutableStateOf<Motivation?>(null); private set
    internal var previousWeek by mutableStateOf<Motivation?>(null); private set
    internal val communityBadge get() = motivation?.badge(socialUnreadCount) ?: socialUnreadCount
    private var motivationRevision = 0L

    private fun clearMotivation() {
        motivationRevision++
        motivation = null
        previousWeek = null
    }

    // A cold-start badge must not block training or surface social errors over it.
    internal suspend fun preloadCommunityBadge() {
        if (token.isEmpty() || !socialOnline || screen == Screen.Social) return
        val revision = socialRevision
        val version = motivationRevision
        try {
            val alerts = socialGet("/api/social/notifications/")
            if (revision == socialRevision && screen != Screen.Social)
                socialUnreadCount = parseSocialNotifications(alerts).unreadCount
            if (version == motivationRevision && screen != Screen.Social) {
                val data = api.motivation(0)
                if (version == motivationRevision && screen != Screen.Social) motivation = data
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Opening Community retries with normal error handling. */ }
    }

    internal fun loadMotivation(week: Int = 0) = run("social-week-$week") {
        requireSocialOnline()
        val version = motivationRevision
        val data = api.motivation(week)
        if (version == motivationRevision) {
            if (week == 0) {
                if (motivation?.start != data.start || motivation?.joined != data.joined) previousWeek = null
                motivation = data
            } else previousWeek = data
        }
    }

    internal fun updateMotivation(action: MotivationAction, submitted: () -> Unit = {}) = run("social-motivation") {
        requireSocialOnline()
        api.submitMotivation(action)
        // Do not invite a second POST if only the subsequent GET fails.
        clearMotivation()
        submitted()
        val version = motivationRevision
        val fresh = api.motivation(0)
        if (version == motivationRevision) motivation = fresh
    }

    fun searchSocialPeople(query: String) {
        socialQuery = query
        val revision = ++searchRevision
        searchJob?.cancel()
        socialPages.remove("search")
        val path = socialUserSearchPath(query)
        socialSearching = path != null
        if (path == null) return
        searchJob = viewModelScope.launch {
            try {
                delay(350)
                val result = socialGet(path)
                if (revision == searchRevision) socialPages["search"] = socialPage(path, result)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (revision == searchRevision) {
                    if (e is ApiException && e.status == 401) logout()
                    else error = e.message ?: "Не удалось выполнить поиск"
                }
            } finally { if (revision == searchRevision) socialSearching = false }
        }
    }

    fun loadSocialList(key: String, more: Boolean = false) = run("social-page-$key") {
        requireSocialOnline()
        val revision = socialRevision
        val before = socialPages[key]
        val path = if (more) before?.next ?: return@run else socialListPath(key) ?: return@run
        val result = socialGet(path)
        if (revision != socialRevision || socialPages[key] !== before) return@run
        socialPages[key] = socialPage(path, result, if (more) before?.rows.orEmpty() else emptyList())
        if (key == "notifications") {
            socialUnreadCount = result.optInt("unread_count")
            socialPages[key] = socialPages[key]!!.let { it.copy(rows = socialNotes(it.rows)) }
        }
    }

    private fun updateSocialRows(key: String, transform: (List<JSONObject>) -> List<JSONObject>) {
        val page = socialPages[key] ?: return
        socialPages[key] = page.copy(rows = transform(page.rows))
    }

    fun openSocialFriend(id: Int) = run("social-friend") {
        requireSocialOnline()
        val revision = socialRevision
        if (id > 0) {
            val profile = socialGet("/api/social/profile/$id/")
            if (revision != socialRevision) return@run
            closeSocialWorkout()
            socialPages.remove("profile:$id")
            socialFriend = profile
        }
    }
    fun closeSocialFriend() { socialFriend = null }

    fun changeConnection(user: JSONObject, action: ConnectionAction) = run("social-connection") {
        requireSocialOnline()
        require(socialUserId(user) != socialProfile.optInt("id"))
        api.changeConnection(user, action)
        socialRevision++
        closeSocialFriend()
        closeSocialWorkout()
        searchJob?.cancel(); searchRevision++; socialSearching = false
        socialPages.clear()
        clearMotivation()
        socialUnreadCount = 0
        if (screen == Screen.Social) {
            refresh()
            if (socialQuery.isNotBlank()) searchSocialPeople(socialQuery)
            for (key in listOf("friends", "followers", "following", "follow-requests")) loadSocialList(key)
        }
        if (action == ConnectionAction.Unblock) loadSocialList("blocked")
    }

    fun setSocialFollow(user: JSONObject, follow: Boolean) = run("social-follow-${socialUserId(user)}") {
        requireSocialOnline()
        val id = socialUserId(user)
        require(id > 0 && id != socialProfile.optInt("id"))
        val result = api.call("/api/social/users/$id/follow/", if (follow) "POST" else "DELETE") as JSONObject
        val status = if (follow) result.getString("status") else null
        socialRevision++
        socialPages.remove("profile:$id")
        val related = socialRelation(user, status)
        for (key in listOf("search", "followers", "following")) updateSocialRows(key) { rows ->
            rows.mapNotNull { row -> when {
                row.optInt("id") != id -> row
                key == "following" && status != "accepted" -> null
                else -> socialRelation(row, status)
            } }
        }
        if (socialFriend?.optInt("id") == id) {
            socialFriend = socialRelation(socialFriend!!, status).apply { if (!follow) remove("stats") }
        }
        if (status == "accepted") {
            updateSocialRows("following") { (listOf(related) + it).distinctBy { row -> row.optInt("id") } }
            loadSocialList("feed")
        } else if (!follow) {
            updateSocialRows("feed") { rows -> rows.filterNot { it.optJSONObject("owner")?.optInt("id") == id } }
            if (socialWorkout?.optJSONObject("owner")?.optInt("id") == id) closeSocialWorkout()
        }
        if (socialFriend?.optInt("id") == id) {
            val fresh = socialGet("/api/social/profile/$id/")
            if (socialFriend?.optInt("id") == id) socialFriend = fresh
        }
        refreshSocialStats()
    }

    private suspend fun refreshSocialStats() {
        loadSocialList("friends")
        socialPrivacy = socialGet("/api/social/privacy/")
        val id = socialProfile.optInt("id")
        if (id > 0) {
            val fresh = socialGet("/api/social/profile/$id/")
            socialProfile = JSONObject(socialProfile.toString()).put("stats", fresh.optJSONObject("stats"))
        }
    }

    fun resolveSocialRequest(requestId: Int, accept: Boolean) = run("social-request-$requestId") {
        requireSocialOnline()
        api.call("/api/social/follow-requests/$requestId/${if (accept) "accept" else "reject"}/", "POST")
        updateSocialRows("follow-requests") { rows -> rows.filterNot { it.optInt("id") == requestId } }
        socialRevision++
        if (accept) {
            loadSocialList("followers")
            loadSocialList("feed")
        }
        refreshSocialStats()
    }

    fun openSocialWorkout(id: Int) = run("social-detail") {
        requireSocialOnline()
        val revision = socialRevision
        val path = "/api/social/workouts/$id/"
        coroutineScope {
            val workout = async { socialGet(path) }
            val comments = async { socialGet(path + "comments/") }
            val detail = workout.await()
            val page = socialPage(path + "comments/", comments.await())
            if (revision != socialRevision) return@coroutineScope
            socialPages["comments"] = page
            socialWorkout = detail
            updateSocialRows("feed") { rows -> rows.map { if (it.optInt("id") == id) detail else it } }
        }
    }
    fun closeSocialWorkout() { socialWorkout = null; socialPages.remove("comments") }

    private fun changeWorkout(id: Int, transform: (JSONObject) -> JSONObject) {
        socialRevision++
        for (key in socialPages.keys.filter { it == "feed" || it.startsWith("profile:") || it == "publications" }) {
            updateSocialRows(key) { rows -> rows.map { if (it.optInt("id") == id) transform(it) else it } }
        }
        socialWorkout?.takeIf { it.optInt("id") == id }?.let { socialWorkout = transform(it) }
    }
    fun toggleSocialFire(item: JSONObject) = run("social-fire-${item.optInt("id")}") {
        requireSocialOnline()
        val id = item.getInt("id")
        require(item.getJSONObject("owner").getInt("id") != socialProfile.optInt("id"))
        val method = if (item.optBoolean("fired_by_me")) "DELETE" else "POST"
        val result = api.call("/api/social/workouts/$id/fire/", method) as JSONObject
        changeWorkout(id) { applySocialFire(it, result) }
    }
    fun toggleSocialLike(item: JSONObject) = run("social-like-${item.optInt("id")}") {
        requireSocialOnline()
        val id = item.getInt("id")
        require(item.getJSONObject("owner").getInt("id") != socialProfile.optInt("id"))
        val liked = !item.optBoolean("liked_by_me")
        val result = api.call("/api/social/workouts/$id/like/", if (liked) "POST" else "DELETE") as JSONObject
        changeWorkout(id) { applySocialLike(it, result.optBoolean("liked", liked)).apply {
            if (result.has("like_count")) put("like_count", result.getInt("like_count"))
        } }
    }
    private fun changeCommentCount(id: Int, delta: Int) = changeWorkout(id) {
        JSONObject(it.toString()).put("comment_count", (it.optInt("comment_count") + delta).coerceAtLeast(0))
    }
    fun addSocialComment(workoutId: Int, text: String) = run("social-comment") {
        requireSocialOnline(); require(text.isNotBlank()) { "Введите комментарий" }
        val created = api.call("/api/social/workouts/$workoutId/comments/", "POST", obj("text" to text.trim())) as JSONObject
        if (socialDrafts[workoutId] == text) socialDrafts.remove(workoutId)
        if (socialWorkout?.optInt("id") == workoutId) updateSocialRows("comments") { it + created }
        changeWorkout(workoutId) {
            JSONObject(it.toString()).put("comment_count", it.optInt("comment_count") + 1).put("latest_comment", created)
        }
    }
    fun deleteSocialComment(commentId: Int, workoutId: Int) = run("social-comment-$commentId") {
        requireSocialOnline()
        require(socialList("comments").rows.any { it.optInt("id") == commentId && it.optBoolean("can_delete") })
        api.call("/api/social/comments/$commentId/", "DELETE")
        if (socialWorkout?.optInt("id") == workoutId) updateSocialRows("comments") { rows -> rows.filterNot { it.optInt("id") == commentId } }
        changeCommentCount(workoutId, -1)
        refreshLatestComment(workoutId, commentId, null)
    }
    fun editSocialComment(commentId: Int, text: String, workoutId: Int) = run("social-comment-$commentId") {
        requireSocialOnline(); require(text.isNotBlank()) { "Введите комментарий" }
        require(socialList("comments").rows.any { it.optInt("id") == commentId && it.optJSONObject("user")?.optInt("id") == socialProfile.optInt("id") })
        val updated = api.call("/api/social/comments/$commentId/", "PATCH", obj("text" to text.trim())) as JSONObject
        if (socialWorkout?.optInt("id") == workoutId) updateSocialRows("comments") { rows -> rows.map { if (it.optInt("id") == commentId) updated else it } }
        refreshLatestComment(workoutId, commentId, updated)
    }
    private fun refreshLatestComment(workoutId: Int, commentId: Int, updated: JSONObject?) = changeWorkout(workoutId) {
        if (it.optJSONObject("latest_comment")?.optInt("id") == commentId)
            JSONObject(it.toString()).put("latest_comment", updated ?: JSONObject.NULL) else it
    }
    private fun invalidateWorkoutFeed() {
        socialPages.remove("feed")
        socialPages.remove("publications")
        socialPages.remove("profile:${socialProfile.optInt("id")}")
        // Navigation always requests a fresh first page. Never block training on social I/O.
        if (screen == Screen.Social && socialOnline) refresh()
    }

    // Only the server can confirm an automatic publication. No POST or offline write.
    internal suspend fun readPublicationStatus(expected: JSONObject): JSONObject? {
        val account = token
        if (!socialOnline || account.isBlank()) return null
        val result = socialGet(publicationPath(expected.text("date")))
        if (account != token || expected !== plan || result.text("date") != date ||
            result.optInt("id") != expected.optInt("id")) return null
        return applyPublication(JSONObject(), result)
    }

    internal suspend fun readPublicationPrivacy() {
        val account = token
        val revision = socialRevision
        if (account.isBlank() || !socialOnline) return
        val privacy = socialGet("/api/social/privacy/")
        if (account == token && revision == socialRevision) socialPrivacy = privacy
    }

    fun openPublication(date: String) {
        if (publicationLoading || date.isEmpty()) return
        val revision = ++publicationRevision
        publicationDate = date; publicationPreview = null; publicationLoading = true; error = null
        viewModelScope.launch {
            try {
                requireSocialOnline()
                val preview = socialGet(publicationPath(date))
                if (revision == publicationRevision && publicationDate == date) publicationPreview = preview
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (revision == publicationRevision) error = e.message ?: "Не удалось открыть публикацию"
            } finally { if (revision == publicationRevision) publicationLoading = false }
        }
    }
    fun closePublication() { publicationRevision++; publicationPreview = null; publicationDate = ""; publicationLoading = false }

    fun savePublication(date: String, payload: JSONObject) = run("social-publication") {
        requireSocialOnline()
        if (date != publicationDate) return@run
        val result = api.call(publicationPath(date), "PUT", payload) as JSONObject
        if (date != publicationDate) return@run
        closePublication()
        if (payload.has("photo_base64")) postPhotoRevision[result.optInt("id")] = publicationRevision
        publicationChanged(date, result)
        notice = if (result.optBoolean("published")) "Тренировка опубликована" else "Публикация скрыта"
    }
    fun hidePublication(date: String) = run("social-publication") {
        requireSocialOnline()
        val result = obj("audience" to "nobody", "caption" to "", "show_weights" to false,
            "show_tonnage" to false, "comments_enabled" to true)
        api.call(publicationPath(date), "DELETE")
        if (publicationDate == date) closePublication()
        publicationChanged(date, result)
        notice = "Публикация скрыта"
    }
    private fun publicationChanged(date: String, result: JSONObject) {
        socialRevision++
        val own = socialProfile.optInt("id")
        socialPages.remove("profile:$own")
        if (plan.text("date") == date) plan = applyPublication(plan, result)
        if (screen != Screen.Social) socialPages.remove("feed")
        for (key in listOf("feed", "publications")) updateSocialRows(key) { rows ->
            rows.mapNotNull { row ->
                if (row.text("date") == date && row.optJSONObject("owner")?.optInt("id") == own)
                    result.takeIf { it.optBoolean("published") } else row
            }
        }

        if (screen == Screen.Social) {
            refreshMyPublications()
            if (own > 0) loadSocialList("profile:$own")
        }
    }
    fun refreshMyPublications() = run("social-page-publications") {
        requireSocialOnline()
        val result = socialGet("/api/social/publications/")
        socialPages["publications"] = socialPage("/api/social/publications/", result)
    }
    fun markSocialNotificationsRead() = run("social-notifications") {
        requireSocialOnline()
        val result = api.call("/api/social/notifications/read/", "POST", socialReadAll()) as JSONObject
        socialRevision++
        updateSocialRows("notifications") { rows -> rows.map { JSONObject(it.toString()).put("is_read", true) } }
        socialUnreadCount = result.optInt("unread_count")
    }
    fun updateSocialPrivacy(payload: JSONObject) = run("social-privacy") {
        requireSocialOnline()
        socialPrivacy = api.call("/api/social/privacy/", "PATCH", payload) as JSONObject
        if (payload.text("workout_visibility") == "nobody") {
            val own = socialProfile.optInt("id")
            socialPages.remove("publications")
            socialPages.remove("profile:$own")
            updateSocialRows("feed") { rows -> rows.filterNot { it.optJSONObject("owner")?.optInt("id") == own } }
            if (socialWorkout?.optJSONObject("owner")?.optInt("id") == own) closeSocialWorkout()
        }
        socialRevision++
        socialProfile = JSONObject(socialProfile.toString()).apply {
            put("display_name", socialPrivacy.text("display_name"))
            put("nickname", socialPrivacy.opt("nickname"))
        }
        notice = "Профиль обновлён"
    }
    fun uploadSocialAvatar(upload: UploadFile, onDone: () -> Unit = {}) = run("social-avatar") {
        try {
            requireSocialOnline(); validateSocialAvatar(upload.name, upload.mime, upload.file.length())
            val result = api.multipart("/api/social/avatar/", files = listOf("avatar" to upload)) as JSONObject
            socialProfile = JSONObject(socialProfile.toString()).apply {
                val url = result.text("avatar_url").ifBlank { result.text("url") }; if (url.isNotBlank()) put("avatar_url", url)
            }
            socialRevision++; avatarRevision = System.currentTimeMillis()
            onDone(); notice = "Аватар обновлён"
        } finally { upload.file.delete() }
    }
    fun deleteSocialAvatar() = run("social-avatar") {
        requireSocialOnline(); api.call("/api/social/avatar/", "DELETE")
        socialRevision++; avatarRevision = 0
        socialProfile = JSONObject(socialProfile.toString()).put("avatar_url", JSONObject.NULL); notice = "Аватар удалён"
    }
    private suspend fun load(target: Screen = screen, requestedDate: String = date, generation: Long = refreshGeneration) {
        val account = token; val repo = repository()
        fun applies() = token == account && screen == target && generation == refreshGeneration && (target != Screen.Workout || date == requestedDate)
        requestWorkoutSync()
        when (target) {
            Screen.Programs -> {
                val result = coroutineScope { val f = async { api.call("/api/programs/folders/").rows() }; val t = async { api.call("/api/programs/templates/").rows() }; f.await() to t.await() }
                if (applies()) { folders = result.first; templates = result.second }
            }
            Screen.Workout -> {
                val revision = repo.revision(requestedDate)
                try {
                    val readStarted = System.currentTimeMillis()
                    val response = api.call("/api/workouts/plan/?date=$requestedDate", useLocalFallback = false) as JSONObject
                    val received = withContext(Dispatchers.Default) { normalizePlan(response) }
                    val accepted = repo.acceptRemote(requestedDate, revision, received, readStarted)
                    if (applies() && accepted != null && repo.revision(requestedDate) == accepted.revision) { plan = accepted.plan; usingLocalData = false }
                } catch (e: IOException) {
                    if (!isTransientLocalFailure(e)) throw e
                    val stored = repo.read(requestedDate) ?: throw e
                    if (applies() && repo.revision(requestedDate) == revision) { plan = stored; usingLocalData = true }
                }
                if (applies()) recommendations = emptyList()
                // Keep the program definition needed for dates not yet opened offline.
                if (isOnline()) try {
                    coroutineScope {
                        val f = async { api.all("/api/programs/folders/") }
                        val t = async { api.all("/api/programs/templates/") }
                        val folderRows = f.await().rows(); val templateRows = t.await().rows()
                        if (applies()) { folders = folderRows; templates = templateRows }
                    }
                } catch (e: IOException) { if (e is ApiException && e.status == 401) throw e }
                try { val received = api.call("/api/workouts/music/tracks/").rows(); if (applies()) tracks = received }
                catch (e: IOException) { if (e is ApiException && e.status == 401) throw e }
            }
            // #40: analytics reads whatever LocalDataStore already holds first, then
            // requests only the network data still missing or refreshable.
            Screen.Analytics -> coroutineScope {
                val period = analyticsRangeQuery(range)
                suspend fun cached(path: String): Any? = withContext(Dispatchers.IO) {
                    runCatching { localData().snapshot(path)?.value }.getOrNull()
                }
                val d = async { cached("/api/analytics/days/?$period") ?: api.call("/api/analytics/days/?$period") }
                val w = async { cached("/api/analytics/body-weight/?$period") ?: api.call("/api/analytics/body-weight/?$period") }
                val e = async { cached("/api/analytics/exercises/?$period") ?: api.call("/api/analytics/exercises/?$period") }
                val t = async { cached("/api/analytics/program-trends/?range=$range&granularity=$granularity") ?: api.call("/api/analytics/program-trends/?range=$range&granularity=$granularity") }
                val f = async { cached("/api/programs/folders/") ?: api.call("/api/programs/folders/") }
                val rd = d.await().rows(); val rw = w.await().rows(); val re = e.await().rows(); val rt = t.await(); val rf = f.await().rows()
                val queue = withContext(Dispatchers.IO) { offline().queue() }
                if (applies()) { days = rd; weights = analyticsWeightRows(withQueuedWeights(rw, queue), range); exerciseStats = re; trends = rt as JSONObject; folders = rf }
            }
            Screen.Technique -> { val received = api.all("/api/technique-reviews/").rows(); if (applies()) reviews = received }
            Screen.Social -> {
                requireSocialOnline()
                val revision = socialRevision
                coroutineScope {
                    val feed = async { socialGet("/api/social/feed/") }
                    val notes = async { socialGet("/api/social/notifications/") }
                    val settings = async { socialGet("/api/social/privacy/") }
                    val accountProfile = async { socialGet("/api/profile/") }
                    val firstPage = feed.await()
                    if (applies() && revision == socialRevision) socialPages["feed"] = socialPage("/api/social/feed/", firstPage)
                    val alerts = notes.await()
                    if (applies() && revision == socialRevision) {
                        socialPages["notifications"] = socialPage("/api/social/notifications/", alerts).let { it.copy(rows = socialNotes(it.rows)) }
                        socialUnreadCount = parseSocialNotifications(alerts).unreadCount
                    }
                    val privacy = settings.await()
                    val base = accountProfile.await()
                    val id = socialAccountId(base) ?: (readLocal("local:social-account") as? JSONObject)?.let(::socialAccountId)
                    val own = if (id != null) socialGet("/api/social/profile/$id/") else
                        JSONObject(privacy.toString()).put("avatar_url", base.opt("avatar_url"))
                    if (applies() && revision == socialRevision) {
                        socialProfile = own
                        socialPrivacy = privacy
                    }
                }
            }
            Screen.Assistant -> {
                val p = api.call("/api/profile/preferences/") as JSONObject; val f = api.call("/api/programs/folders/").rows()
                if (applies()) { preferences = p; folders = f }
            }
            Screen.Settings -> {
                val p = api.call("/api/profile/") as JSONObject; val pref = api.call("/api/profile/preferences/") as JSONObject
                if (applies()) { profile = p; preferences = pref }
                try { val received = api.call("/api/workouts/music/tracks/").rows(); if (applies()) tracks = received }
                catch (e: IOException) { if (e is ApiException && e.status == 401) throw e }
            }
        }
        if (preferences.length() == 0) try { val p = api.call("/api/profile/preferences/") as JSONObject; if (applies()) preferences = p }
        catch (e: IOException) { if (e is ApiException || target != Screen.Workout) throw e }
    }
    fun save(path: String, data: JSONObject, id: Any? = null, onSaved: (() -> Unit)? = null) = run {
        api.call(path + (id?.let { "$it/" } ?: ""), if (id == null) "POST" else "PATCH", data)
        onSaved?.invoke(); load(); notice = "Сохранено"
    }
    fun delete(path: String, onDeleted: (() -> Unit)? = null) = run {
        if (path.startsWith("/api/workouts/logs/") && !setsEditable) return@run
        api.call(path, "DELETE")
        Regex("^/api/technique-reviews/(\\d+)/$").matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()?.let { reviewId ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LocalMediaStore(getApplication(), token).removeReviewVideo(reviewId) }
        }
        onDeleted?.invoke(); load(); notice = "Удалено"
    }
    fun preferences(data: JSONObject) = run {
        preferences = api.call("/api/profile/preferences/", "PUT", data) as JSONObject
        notice = "Настройки сохранены"
    }
    fun loadCatalog(query: String = "") = run("catalog") {
        catalog = api.call("/api/exercises/?q=${java.net.URLEncoder.encode(query, "UTF-8")}").rows()
    }
    fun loadCustomExercises() = run { customExercises = api.call("/api/exercises/custom/").rows() }
    /** Parse the deterministic APK-bundled catalog assets. */
    fun bundledCatalogAsset(name: String): JSONObject = getApplication<Application>().assets
        .open("catalog/$name.json").bufferedReader().use { JSONObject(it.readText()) }
    fun loadBundledCatalog() {
        try {
            bundledCatalog = parseBundledCatalog(bundledCatalogAsset("exercises"))
        } catch (_: Exception) { bundledCatalog = emptyList() }
        if (catalogFacets.length() == 0) try {
            catalogFacets = bundledCatalogAsset("facets")
        } catch (_: Exception) { }
    }
    private var bundledCatalog: List<JSONObject> = emptyList()
    fun bundledExercise(id: String): JSONObject? {
        if (bundledCatalog.isEmpty()) loadBundledCatalog()
        return bundledCatalog.firstOrNull { it.text("id") == id }
    }
    fun loadExerciseCatalog(filters: CatalogFilters = CatalogFilters(), limit: Int = 24) = run("catalog") {
        if (!isOnline()) {
            // The APK ships the complete system catalog: full offline browse.
            loadBundledCatalog()
            catalog = filterSystemCatalog(bundledCatalog, filters).take(limit)
            try { customExercises = (localData().read("/api/exercises/custom/")?.rows().orEmpty()) } catch (_: Exception) { }
            usingLocalData = true
            return@run
        }
        coroutineScope {
            val facets = if (catalogFacets.length() == 0) async { api.call("/api/exercises/facets/") as JSONObject } else null
            val system = async { api.call(catalogPath(filters, limit = limit)).rows() }
            val custom = async { api.call("/api/exercises/custom/").rows() }
            facets?.await()?.let { catalogFacets = it }
            catalog = system.await(); customExercises = custom.await()
        }
    }
    fun createCustomExercise(fields: List<Pair<String, String>>, photo: UploadFile?, onCreated: (JSONObject) -> Unit) = run("catalog-write") {
        val created = api.multipart(
            "/api/exercises/custom/",
            fields = fields,
            files = photo?.let { listOf("photo" to it) }.orEmpty(),
        ) as JSONObject
        customExercises = listOf(created) + customExercises.filter { it.optInt("id") != created.optInt("id") }
        onCreated(created); notice = "Упражнение создано"
    }
    fun updateCustomExercise(id: Int, fields: List<Pair<String, String>>, photo: UploadFile?, onSaved: (JSONObject) -> Unit) = run("catalog-write") {
        val updated = api.multipart(
            "/api/exercises/custom/$id/",
            method = "PATCH",
            fields = fields,
            files = photo?.let { listOf("photo" to it) }.orEmpty(),
        ) as JSONObject
        customExercises = replaceCustomExercise(customExercises, updated)
        onSaved(updated); notice = "Упражнение обновлено"
    }
    fun deleteCustomExercise(id: Int, onDeleted: () -> Unit = {}) = run("catalog-write") {
        api.call("/api/exercises/custom/$id/", "DELETE")
        customExercises = removeCustomExercise(customExercises, id)
        onDeleted(); notice = "Упражнение удалено"
    }
    var widgetPreview by mutableStateOf<java.io.File?>(null); private set
    var widgetLoading by mutableStateOf(false); private set
    var widgetDate by mutableStateOf(""); private set
    val changingWorkoutStatus get() = operations.containsKey("workout-status")
    val setsEditable get() = plan.allowsSetWrite(date, changingWorkoutStatus)
    val workoutStatusBlocker get() = if (watchMeta.hasWatchConflict) "Сначала выберите версию подхода." else statusBlocker(plan, date, workoutTimerActive || timerChanging,
        workoutSaving, maxOf(pendingCount, workoutSync.pending), workoutSync.syncing)

    fun changeWorkoutStatus(expected: JSONObject, reason: String = "") {
        if (expected !== plan || token.isEmpty() || changingWorkoutStatus || busy) return
        val resume = expected.finishedEarly
        if (!resume && !workoutProgress(expected).canFinish) return
        workoutStatusBlocker?.let { error = it; return }
        val selected = date
        val account = token
        val repo = repository()
        val revision = repo.revision(selected)
        run("workout-status") {
            require(isOnline()) { "Для изменения статуса подключитесь к интернету." }
            closeWorkoutWidget()
            publicationPreview = null
            val snapshot = try {
                repo.changeStatus(selected, revision, expected.getInt("id"), resume, reason)
            } catch (e: Exception) {
                if (e is CancellationException || e is ApiException && e.status == 401 || date == selected) throw e
                return@run
            }
            if (account == token && date == selected && repo.revision(selected) == snapshot.revision) {
                if (snapshot.plan.text("status") in finishedStatuses) {
                    publicationRevision++; publicationPreview = null
                }
                invalidateWorkoutFeed()
                plan = snapshot.plan
                recommendations = emptyList()
                usingLocalData = false
            }
        }
    }

    fun openWorkoutWidget(date: String) = run("widget") {
        if (changingWorkoutStatus || !widgetAvailable(plan, date, workoutSaving) || this.date != date) return@run
        val requestedPlan = plan
        widgetPreview = null; widgetDate = date; widgetLoading = true
        try {
            require(isOnline()) { "Виджет итогов генерируется на сервере — подключитесь к интернету." }
            val bytes = api.binary(workoutWidgetPath(date))
            if (!changingWorkoutStatus && requestedPlan === plan && this.date == date && widgetAvailable(plan, date, workoutSaving)) {
                widgetPreview = WorkoutWidgetStore(getApplication()).preview(date, bytes)
            }
        } finally { widgetLoading = false }
    }
    fun closeWorkoutWidget() { widgetPreview = null }
    fun saveWorkoutWidget() = run("widget") {
        val file = widgetPreview ?: return@run
        WorkoutWidgetStore(getApplication()).saveToGallery(widgetDate, file.readBytes())
        notice = "Изображение сохранено в галерею"
    }
    fun shareWorkoutWidget(context: android.content.Context) {
        val file = widgetPreview ?: return
        val uri = WorkoutWidgetStore(context).shareUri(file)
        context.startActivity(Intent.createChooser(widgetShareIntent(uri, widgetDate), "Итоги тренировки"))
    }
    fun placeCatalogExercise(exercise: CatalogExercise, template: JSONObject, rows: List<PlacementRow>, onSaved: () -> Unit) = run("catalog-write") {
        api.call("/api/programs/template-exercises/", "POST", placementPayload(template.getInt("id"), exercise, rows))
        load(); notice = "Упражнение добавлено"; onSaved()
    }
    private fun localWorkoutWrite(key: String, saved: (() -> Unit)? = null, write: suspend (WorkoutRepository) -> WorkoutSnapshot) {
        if (token.isEmpty() || !savingKeys.add(key)) return
        val account = token; val repo = repository()
        closeWorkoutWidget()
        workoutSaving++; error = null
        viewModelScope.launch {
            try {
                // Once accepted, a local write survives a ViewModel teardown. No network is awaited here.
                val snapshot = withContext(NonCancellable) { write(repo) }
                if (token == account) {
                    if (date == snapshot.date && repo.revision(snapshot.date) == snapshot.revision) plan = snapshot.plan
                    pendingCount = repo.state.value.pending
                    saved?.invoke(); requestWorkoutSync()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (token == account) error = "Не удалось сохранить на устройстве. Повторите действие. ${e.message.orEmpty()}" }
            finally { savingKeys.remove(key); workoutSaving-- }
        }
    }
    fun logSet(exercise: JSONObject, set: JSONObject, reps: String, weight: String, time: String, existing: JSONObject?, workoutDay: Int = plan.optInt("id"), workoutDate: String = date, onSaved: (() -> Unit)? = null) {
        if (changingWorkoutStatus || (workoutDate == date && plan.finishedEarly)) {
            error = "Сначала возобновите тренировку."
            return
        }
        val body = try { setLogPayload(workoutDay, exercise, set.getInt("set_index"), reps, weight, time) }
        catch (e: IllegalArgumentException) { error = e.message; return }
        val path = "/api/workouts/logs/" + (existing?.takeUnless { it.optBoolean("queued") }?.let { "${it.getInt("id")}/" } ?: "")
        val key = existing?.text("queue_key")?.takeIf { it.isNotBlank() } ?: "set:$workoutDate:${exercise.getInt("template_exercise_id")}:${set.getInt("set_index")}"
        val base = plan
        localWorkoutWrite(key, onSaved) { it.stage(key, path, if (existing == null || existing.optBoolean("queued")) "POST" else "PATCH", workoutDate, body, existing?.takeUnless { it.optBoolean("queued") }, base) }
    }
    private fun beginRest(pending: JSONObject, duration: Int, clearExecution: Boolean = false) {
        timerChanging = true
        val deadline = if (duration > 0) System.currentTimeMillis() + duration * 1000L else 0L
        val saved = obj("duration" to duration, "date" to pending.text("date"), "plan_id" to pending.optInt("plan_id"), "pending" to pending)
        timerWrite({ if (clearExecution) it.clear("execution"); it.save("rest", deadline, saved) }) {
            executionEnd = 0; executionPending = null
            restDuration = duration; restPending = pending; restEnd = deadline
            restAutoAttempted = false; timerCollapsed = false; timerChanging = false; error = null
        }
    }
    fun openRest(exercise: JSONObject, set: JSONObject, reps: String, weight: String, time: String,
        workoutDay: Int = plan.optInt("id"), workoutDate: String = date, restSeconds: Int? = null, finalSet: Boolean? = null) {
        if (!setsEditable || workoutDate != date || timerChanging || workoutTimerActive) return
        val pending = obj("exercise" to exercise, "set" to set, "reps" to reps, "weight" to weight, "time" to time,
            "date" to workoutDate, "plan_id" to workoutDay, "is_final" to (finalSet ?: isFinalWorkoutSet(plan, exercise, set)))
        beginRest(pending, restSeconds ?: restSecondsForSet(plan, exercise, set))
    }
    fun editRest(field: String, value: String) {
        val pending = restPending ?: return
        if (field !in listOf("reps", "weight", "time")) return
        val updated = JSONObject(pending.toString()).put(field, value)
        restPending = updated
        timerWrite({ it.update("rest", obj("pending" to updated)) })
    }
    fun collapseWorkoutTimer(collapsed: Boolean) {
        timerCollapsed = collapsed
        val kind = if (executionUntil > 0) "execution" else "rest"
        timerWrite({ it.update(kind, obj("collapsed" to collapsed)) })
    }
    fun cancelWorkoutTimer() {
        timerGeneration++; timerChanging = false
        executionEnd = 0; executionPending = null; restEnd = 0; restPending = null; timerCollapsed = false; executionDone = null; error = null
        timerWrite({ it.clear("rest", dismissSignal = true); it.clear("execution", dismissSignal = true) })
    }
    fun finishRest() {
        val pending = restPending
        if (pending == null) { restUntil = 0; return }
        logSet(pending.getJSONObject("exercise"), pending.getJSONObject("set"), pending.text("reps"), pending.text("weight"), pending.text("time"), null,
            pending.getInt("plan_id"), pending.getString("date"), onSaved = { restUntil = 0 })
    }
    fun startExecution(exercise: JSONObject, set: JSONObject, reps: String, weight: String, time: String) {
        val seconds = time.toIntOrNull() ?: return
        if (!setsEditable || seconds <= 0 || timerChanging || workoutTimerActive) return
        timerChanging = true
        val now = System.currentTimeMillis(); val deadline = now + seconds * 1000L
        val state = obj("exercise" to exercise, "set" to set, "reps" to reps, "weight" to weight, "time" to time,
            "date" to date, "plan_id" to plan.getInt("id"), "started_at" to now, "end_at" to deadline,
            "rest_seconds" to restSecondsForSet(plan, exercise, set), "is_final" to isFinalWorkoutSet(plan, exercise, set))
        timerWrite({ it.save("execution", deadline, state) }) {
            timerCollapsed = false; error = null; executionPending = state; executionEnd = deadline; timerChanging = false
        }
    }
    fun executionState(): JSONObject? = executionPending
    fun finishExecution(now: Long = System.currentTimeMillis()) {
        if (timerChanging) return
        val state = executionPending ?: return
        val pending = obj("exercise" to state.getJSONObject("exercise"), "set" to state.getJSONObject("set"), "reps" to state.text("reps"), "weight" to state.text("weight"),
            "time" to executionSeconds(state, now).toString(), "plan_id" to state.getInt("plan_id"), "date" to state.getString("date"), "is_final" to state.optBoolean("is_final"))
        beginRest(pending, state.optInt("rest_seconds", 10), clearExecution = true)
    }
    fun advanceWorkoutTimer(now: Long = System.currentTimeMillis()) {
        if (token.isEmpty() || timerChanging) return
        if (executionUntil > 0 && executionUntil <= now) { signalTimer(true); finishExecution(now) }
        else if (restPending != null && restDuration > 0 && restUntil <= now && !restAutoAttempted) {
            signalTimer(false); restAutoAttempted = true; finishRest()
        }
    }
    fun signalTimer(execution: Boolean) { timerWrite({ it.signalIfDue(if (execution) "execution" else "rest") }) }
    fun weighIn(value: String) {
        val kg = value.replace(',', '.').toDoubleOrNull()
        if (kg == null || kg !in 20.0..400.0) { error = "Укажите вес от 20 до 400 кг"; return }
        val workoutDate = date; val base = plan; val key = "weight:$workoutDate"
        localWorkoutWrite(key) { it.stage(key, "/api/workouts/weigh-in/", "PUT", workoutDate, obj("date" to workoutDate, "weight_kg" to kg), null, base) }
    }
    fun undoCompletedSet(log: JSONObject, onUndone: () -> Unit) {
        if (!setsEditable) return
        val base = plan; val workoutDate = date
        localWorkoutWrite("undo:${log.optInt("template_exercise")}:${log.optInt("set_index")}", onUndone) { it.undo(log, workoutDate, base) }
    }
    fun cancelQueued(log: JSONObject) = undoCompletedSet(log) {}
    private suspend fun syncBeforeAnalysis() {
        while (workoutSaving > 0) delay(10)
        val account = token; val repo = repository()
        if (repo.state.value.pending == 0) return
        require(isOnline()) { "Результаты сохранены на устройстве. Для анализа дождитесь подключения и отправки." }
        repo.synchronize { token == account }
        check(repo.state.value.pending == 0) { "Не удалось отправить результаты для анализа. Они сохранены на устройстве." }
    }
    fun generate(data: JSONObject) = run {
        saveAssistantAnswers(data); drafts().flush()
        require(isOnline()) { "Ответы сохранены на устройстве. Для генерации программы подключитесь к интернету." }
        preferences = api.call("/api/profile/preferences/", "PUT", data) as JSONObject
        preview = api.call("/api/llm-agent/programs/preview/", "POST", data) as JSONObject
        writeLocal("local:preview", requireNotNull(preview))
    }
    fun applyPreview() = run {
        val draft = requireNotNull(preview).getString("draft_id")
        api.call("/api/llm-agent/programs/drafts/$draft/apply/", "POST")
        removeLocal("local:preview")
        preview = null; screen = Screen.Programs; load(); notice = "Программы созданы"
    }
    fun discardPreview() = run("preview") { removeLocal("local:preview"); preview = null }
    fun openChat(programId: Int, mode: String = "program_edit", initialMessage: String? = null) {
        if (chatBusy) return
        val review = mode == "post_workout_review" && initialMessage != null
        val changed = chatProgram != programId || review || chatMode.startsWith("post_workout")
        reviewStart = null
        reviewDate = if (review) date else null
        reviewDraft = ""
        chatMode = mode
        chatProgram = programId
        if (changed) { threadId = null; messages = emptyList() }
        run("chat") {
        chatReferences = api.call("/api/programs/templates/?folder=$programId").rows().flatMap { it.array("template_exercises") }
        if (review) {
            chatThreads = emptyList()
            syncBeforeAnalysis()
            val day = requireNotNull(reviewDate)
            val thread = api.call("/api/llm-agent/threads/", "POST", obj("program_id" to programId, "title" to "Разбор прогресса · $day")) as JSONObject
            val id = thread.getInt("id")
            val result = api.call("/api/llm-agent/threads/$id/messages/", "POST",
                obj("message" to initialMessage, "mode" to mode, "workout_date" to day)) as JSONObject
            val reply = result.getJSONObject("assistant")
            reviewStart = reply.getInt("id")
            threadId = id
            messages = listOf(reply)
            chatMode = "post_workout_chat"
            return@run
        }
        var archive = readLocal("local:threads")?.rows().orEmpty()
        try {
            archive = api.all("/api/llm-agent/threads/").rows()
            writeLocal("local:threads", JSONArray(archive))
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (!(error is ApiException && error.status in listOf(404, 405)) &&
                error !is LocalDataUnavailableException && !isTransientLocalFailure(error)) throw error
        }
        chatThreads = archive.filter { it.optInt("program") == programId }
        val known = readLocal("local:chat:$programId") as? JSONObject
        if (threadId == null) threadId = known?.getInt("id") ?: chatThreads.firstOrNull()?.getInt("id")
        if (threadId == null) {
            require(isOnline()) { "На устройстве пока нет переписки этой программы. Первый запуск чата требует подключения." }
            val result = api.call("/api/llm-agent/threads/", "POST", obj("program_id" to programId)) as JSONObject
            threadId = result.getInt("id"); chatProgram = programId
            writeLocal("local:chat:$programId", result)
            chatThreads = listOf(result) + chatThreads
            writeLocal("local:threads", JSONArray(listOf(result) + archive.filterNot { it.optInt("id") == result.optInt("id") }))
        }
        chatMode = mode
        if (initialMessage != null && mode.startsWith("post_workout")) syncBeforeAnalysis()
        if (initialMessage != null) api.call("/api/llm-agent/threads/$threadId/messages/", "POST", obj("message" to initialMessage, "mode" to mode, "workout_date" to date))
        messages = visibleChat(api.call("/api/llm-agent/threads/$threadId/messages/").rows(), reviewStart)
        }
    }
    fun selectChat(thread: JSONObject) = run("chat") {
        require(thread.optInt("program") == chatProgram && chatThreads.any { it.optInt("id") == thread.optInt("id") })
        val history = api.call("/api/llm-agent/threads/${thread.getInt("id")}/messages/").rows()
        threadId = thread.getInt("id"); messages = history
        writeLocal("local:chat:$chatProgram", thread)
    }
    fun localReviewVideo(reviewId: Int) = if (token.isEmpty()) null else LocalMediaStore(getApplication(), token).reviewVideo(reviewId)
    suspend fun reviewVideo(review: JSONObject): java.io.File = LocalMediaStore(getApplication(), token).downloadReviewVideo(review)
    fun chatDraft(): String = if (reviewDate != null) reviewDraft else if (token.isEmpty() || chatProgram == null) "" else drafts().read("local:chat-draft:$chatProgram")?.text("text").orEmpty()
    fun saveChatDraft(text: String) { if (reviewDate != null) { reviewDraft = text; return }; if (token.isNotEmpty() && chatProgram != null) drafts().write("local:chat-draft:$chatProgram", obj("text" to text)) }
    fun assistantAnswers(): JSONObject = if (token.isEmpty()) JSONObject() else drafts().read("local:assistant-answers") ?: preferences
    fun saveAssistantAnswers(data: JSONObject) { if (token.isNotEmpty()) drafts().write("local:assistant-answers", data) }
    fun send(message: String, onSent: (() -> Unit)? = null) = run("chat") {
        require(message.isNotBlank()) { "Напишите сообщение" }
        val id = requireNotNull(threadId)
        val draftBeforeSend = chatDraft(); val program = chatProgram
        drafts().flush()
        if (chatMode.startsWith("post_workout")) syncBeforeAnalysis()
        api.call("/api/llm-agent/threads/$id/messages/", "POST", obj("message" to message, "mode" to chatMode, "workout_date" to (reviewDate ?: date)))
        if (chatProgram == program && chatDraft() == draftBeforeSend) saveChatDraft("")
        onSent?.invoke()
        messages = visibleChat(api.call("/api/llm-agent/threads/$id/messages/").rows(), reviewStart)
    }
    fun proposal(messageId: Int, apply: Boolean, actionIndex: Int? = null) = run("chat") {
        val result = api.call("/api/llm-agent/threads/$threadId/${if (apply) "apply" else "cancel"}/", "POST", proposalBody(messageId, actionIndex))
        messages = visibleChat(api.call("/api/llm-agent/threads/$threadId/messages/").rows(), reviewStart)
        load()
        val applied = (result as? JSONObject)?.array("applied").orEmpty()
        val skipped = applied.filter { it.text("status") == "skipped" }
        notice = if (actionIndex != null) "Изменение исключено" else if (!apply) "Предложение отклонено" else "Применено: ${applied.size - skipped.size}; пропущено: ${skipped.size}" +
            skipped.joinToString(separator = "\n", prefix = if (skipped.isEmpty()) "" else "\n") { it.text("reason", "Действие не удалось применить") }
    }
    fun recommendations() = run { syncBeforeAnalysis(); recommendations = (api.call("/api/workouts/recommendations/?date=$date") as JSONObject).array("folders") }
    fun applyRecommendations(items: List<JSONObject>) = run {
        api.call("/api/workouts/recommendations/apply/", "POST", obj("date" to date, "items" to JSONArray(items)))
        load(); notice = "Рекомендации применены"
    }
    fun reorder(template: JSONObject, from: Int, to: Int) = run {
        val order = template.array("template_exercises").map { it.getInt("id") }.toMutableList()
        if (to !in order.indices) return@run
        order.add(to, order.removeAt(from))
        val account = token
        val rows = template.array("template_exercises").associateBy { it.getInt("id") }
        val updated = JSONObject(template.toString()).put("template_exercises", JSONArray(order.map { rows.getValue(it) }))
        templates = templates.map { if (it.optInt("id") == template.optInt("id")) updated else it }
        try { api.call("/api/programs/template-exercises/reorder/", "POST", obj("template" to template.getInt("id"), "order" to JSONArray(order))) }
        catch (error: Exception) {
            if (token == account) templates = templates.map { if (it === updated) template else it }
            throw error
        }
        load()
    }
    fun saveDay(day: JSONObject, fields: JSONObject, order: List<Int>, saved: () -> Unit) = run {
        val id = day.optInt("id").takeIf { it > 0 }
        val originalOrder = day.array("template_exercises").map { it.getInt("id") }
        require(order.size == originalOrder.size && order.toSet() == originalOrder.toSet()) { "Состав упражнений изменился. Откройте день заново." }
        api.call("/api/programs/templates/" + (id?.let { "$it/" } ?: ""), if (id == null) "POST" else "PATCH", fields)
        if (id != null && order != originalOrder) api.call("/api/programs/template-exercises/reorder/", "POST", obj("template" to id, "order" to JSONArray(order)))
        saved(); load(); notice = "День сохранён"
    }
    private companion object { val timerLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>() }

    fun uploaded(path: String, field: String, name: String, mime: String, file: java.io.File) = run {
        try {
            val videoKey = "upload:${java.util.UUID.randomUUID()}"
            val video = if (path.startsWith("/api/technique-reviews/")) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                LocalMediaStore(getApplication(), token).preserveVideo(videoKey, file,
                    if (mime == "application/octet-stream") "video/*" else mime)
            } else null
            video?.let { writeLocal("local:video-upload:${it.name}", obj("name" to name, "file" to it.name, "status" to "stored")) }
            val result = api.upload(path, field, name, mime, file)
            if (video != null && result is JSONObject) {
                writeLocal("local:video:${result.getInt("id")}", obj("name" to name, "file" to video.name, "review" to result.getInt("id"), "media_key" to videoKey))
                localData().remove("local:video-upload:${video.name}")
            }
            acceptUpload(path, result)
        } finally { file.delete() }
    }
    fun uploadedMusicBatch(files: List<UploadFile>) = run {
        try {
            val path = "/api/workouts/music/tracks/upload/"
            val result = api.uploadFiles(path, "files", files)
            acceptUpload(path, result)
            notice = "Файлов загружено: ${result.rows().size}"
        } finally { files.forEach { it.file.delete() } }
    }
    private suspend fun acceptUpload(path: String, result: Any) {
            if (path.startsWith("/api/technique-reviews/")) {
                (result as? JSONObject)?.let { reviews = listOf(it) + reviews.filter { previous -> previous.optInt("id") != it.optInt("id") } }
            } else tracks = result.rows() + tracks.filter { previous -> result.rows().none { it.optInt("id") == previous.optInt("id") } }
            notice = "Файл загружен"
            try {
                if (path.startsWith("/api/technique-reviews/")) reviews = api.all("/api/technique-reviews/").rows()
                else tracks = api.call("/api/workouts/music/tracks/").rows()
            } catch (e: IOException) {
                if (e is ApiException) throw e
                notice = "Файл загружен. Не удалось обновить список; повторите обновление."
            }
    }
}