package com.fittodoay.android

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Counts dispatch attempts, not audible playback (see TimerAudioTest for device focus checks). */
class RestSignalTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun uiAndAlarmDispatchOnceAcrossAutosaveCancellationAndRestart() {
        val qa = QaHarness(compose)
        qa.guard(requireNetwork = false)
        val account = "rest-signal:${UUID.randomUUID()}"
        val ui = TimerStore(qa.context, account)
        val receiver = TimerStore(qa.context, account)
        val attempts = AtomicInteger()
        fun dispatch(store: TimerStore) = store.signalIfDue("rest") { attempts.incrementAndGet() }
        fun due(): String {
            // Avoid scheduling an actual broadcast against the enrolled session.
            ui.save("rest", 0L, obj("duration" to 10))
            ui.update("rest", obj("end_at" to System.currentTimeMillis() - 1))
            return requireNotNull(ui.read("rest")).text("id")
        }
        val workers = Executors.newFixedThreadPool(2)
        try {
            val first = due()
            val ready = CyclicBarrier(2)
            val tasks = listOf(ui, receiver).map { store ->
                workers.submit {
                    ready.await(5, TimeUnit.SECONDS)
                    dispatch(store)
                    if (store === ui) ui.clear("rest") // autosave
                }
            }
            tasks.forEach { it.get(10, TimeUnit.SECONDS) }
            dispatch(receiver)
            assertEquals(1, attempts.get())
            assertNull(ui.read("rest"))

            due()
            ui.clear("rest", dismissSignal = true)
            dispatch(receiver)
            assertEquals(1, attempts.get())

            assertNotEquals(first, due())
            assertFalse(receiver.claimSignal("rest", first))
            dispatch(ui)
            dispatch(receiver)
            assertEquals(2, attempts.get())
        } finally {
            workers.shutdownNow()
            ui.clear("rest", dismissSignal = true)
        }
    }
}
