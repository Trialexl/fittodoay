package com.fittodoay.android

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class TimerWriteOrderTest {
    @Test fun autosaveCannotClearRestBeforeQueuedSignal() = runBlocking {
        // Force a legal IO schedule: the second worker runs before the first.
        val workers = ArrayDeque<Runnable>()
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { workers.addLast(block) }
        }
        val lock = Mutex()
        var active: String? = "rest-1"
        val signals = mutableListOf<String>()
        fun submit(action: () -> Unit) = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            writeTimer(lock, io, action)
        }
        submit { active?.let { signals.add(it) } }
        submit { active = null }
        while (workers.isNotEmpty()) workers.removeLast().run()
        assertEquals(listOf("rest-1"), signals)
        assertEquals(null, active)
    }
}
