package com.fittodoay.android

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal suspend fun writeTimer(lock: Mutex, io: CoroutineDispatcher = Dispatchers.IO, action: () -> Unit) {
    // Join the account queue in UI submission order, before IO workers can race.
    // Otherwise autosave can remove the timer and cancel its alarm before signalIfDue.
    withContext(NonCancellable) {
        lock.withLock { withContext(io) { action() } }
    }
}
