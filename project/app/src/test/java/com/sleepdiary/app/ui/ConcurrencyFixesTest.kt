package com.sleepdiary.app.ui

import com.sleepdiary.app.data.DiaryRepository
import com.sleepdiary.app.data.InMemoryDiaryStore
import com.sleepdiary.app.data.SaveNightResult
import com.sleepdiary.app.data.emptyWorkData
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.domain.NightData
import com.sleepdiary.app.domain.ValidationIssue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ConcurrencyFixesTest {

    @Test
    fun b1_flushDoesNotCancelInFlightWrite_andLatestValueDrainsSerially() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val secondDone = CompletableDeferred<Unit>()
            val firstCancelled = AtomicBoolean(false)
            val activeCount = AtomicInteger(0)
            val maxActive = AtomicInteger(0)
            val persisted = Collections.synchronizedList(mutableListOf<String>())

            val writer = SerialDebounceWriter<String>(
                scope = scope,
                debounceMs = 60_000L,
                persist = { value, _, _ ->
                    val current = activeCount.incrementAndGet()
                    maxActive.updateAndGet { maxOf(it, current) }
                    try {
                        if (value == "v1") {
                            firstStarted.complete(Unit)
                            try {
                                releaseFirst.await()
                            } catch (e: CancellationException) {
                                firstCancelled.set(true)
                                throw e
                            }
                        }
                        persisted.add(value)
                        if (value == "v3") secondDone.complete(Unit)
                    } finally {
                        activeCount.decrementAndGet()
                    }
                },
                onPersistFailure = { _, _, _, _ -> false },
            )

            writer.submit("v1", debounce = false)
            withTimeout(2_000L) { firstStarted.await() }

            writer.submit("v2", debounce = true)
            writer.submit("v3", debounce = true)
            assertTrue(writer.hasPending())
            assertTrue(writer.hasActiveDebounce())

            writer.flush()
            assertFalse(writer.hasActiveDebounce())
            assertFalse("flush must not cancel in-flight persist", firstCancelled.get())

            releaseFirst.complete(Unit)
            withTimeout(2_000L) { secondDone.await() }

            assertFalse(firstCancelled.get())
            assertEquals(1, maxActive.get())
            assertEquals(listOf("v1", "v3"), persisted.toList())
            assertFalse(writer.hasPending())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun b1_cancelAndRunWaitsForInFlightSaveBeforeDelete_andDropsPendingDebounce() = runBlocking {
        val store = InMemoryDiaryStore()
        val now = Instant.parse("2026-12-28T09:00:00+08:00")
        val repo = DiaryRepository(store, Clock.fixed(now, ZoneOffset.UTC))
        val day = LocalDate.of(2026, 12, 28)
        val initial = (repo.backfill(day, NightData.empty(day, 1).copy(notes = "initial"), false) as SaveNightResult.Saved).night.data

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saveStarted = CompletableDeferred<Unit>()
            val releaseSave = CompletableDeferred<Unit>()
            val deleteStarted = CompletableDeferred<Unit>()
            val events = Collections.synchronizedList(mutableListOf<String>())
            var staleSaveSawLatest = true

            val writer = SerialDebounceWriter<NightData>(
                scope = scope,
                debounceMs = 60_000L,
                persist = { data, _, isLatest ->
                    events.add("save_start:${data.notes}")
                    if (data.notes == "before-delete") {
                        saveStarted.complete(Unit)
                        releaseSave.await()
                    }
                    repo.saveRecord(day.toString(), data)
                    staleSaveSawLatest = isLatest()
                    events.add("save_end:${data.notes}")
                },
                onPersistFailure = { _, _, _, _ -> false },
            )

            writer.submit(initial.copy(notes = "before-delete"), debounce = false)
            withTimeout(2_000L) { saveStarted.await() }

            // Queue a newer debounced edit that must be dropped by delete.
            writer.submit(initial.copy(notes = "should-be-dropped"), debounce = true)

            val deleteJob = launch(Dispatchers.Default) {
                writer.cancelAndRun {
                    deleteStarted.complete(Unit)
                    events.add("delete")
                    assertTrue(repo.deleteNight(day.toString()))
                }
            }

            // Give deleteJob a moment to reach the mutex; it must stay blocked until save finishes.
            delay(80L)
            assertFalse("delete must wait for in-flight save", deleteStarted.isCompleted)

            releaseSave.complete(Unit)
            withTimeout(2_000L) { deleteJob.join() }

            assertFalse("in-flight save must see isLatest == false after delete cancelled pending", staleSaveSawLatest)
            assertEquals(
                listOf("save_start:before-delete", "save_end:before-delete", "delete"),
                events.toList(),
            )
            assertNotNull(store.nights.getValue(day.toString()).deletedAtMs)
            assertEquals("before-delete", store.nights.getValue(day.toString()).data.notes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun b2_cancellationExceptionPropagates_withoutTriggeringErrorOrToast() = runBlocking {
        val failureCalled = AtomicBoolean(false)
        val persistStarted = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        val writer = SerialDebounceWriter<String>(
            scope = scope,
            debounceMs = 60_000L,
            persist = { _, _, _ ->
                persistStarted.complete(Unit)
                delay(60_000L)
            },
            onPersistFailure = { _, _, _, _ ->
                failureCalled.set(true)
                true
            },
        )

        writer.submit("x", debounce = false)
        withTimeout(2_000L) { persistStarted.await() }
        scope.cancel()
        delay(50L)
        assertFalse("CancellationException must not invoke onPersistFailure", failureCalled.get())

        // Also verify executeNightPersist rethrows CancellationException from reminder refresh.
        val statuses = mutableListOf<NightSaveStatus>()
        val messages = mutableListOf<String>()
        val day = LocalDate.of(2026, 12, 28)
        val night = NightEntity(NightData.empty(day, 1), null, 1, null, 1L, 1L, id = 1L)
        var caughtCancellation = false
        try {
            executeNightPersist(
                save = { SaveNightResult.Saved(night) },
                isLatest = { true },
                onUpdateLocal = { _, _ -> },
                onStatus = { statuses.add(it) },
                onClearStatus = {},
                onMessage = { messages.add(it) },
                onRefreshReminders = { throw CancellationException("cancelled") },
                onRefreshAll = {},
            )
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue(caughtCancellation)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun b2_staleResponsesNeverOverwriteNewerStatusOrEmitMisleadingCallbacks() = runBlocking {
        val day = LocalDate.of(2026, 12, 28)
        val night = NightEntity(NightData.empty(day, 1), null, 2, null, 1L, 100L, id = 1L)
        val statuses = mutableListOf<NightSaveStatus>()
        var cleared = false
        val messages = mutableListOf<String>()
        var refreshedAll = false
        var refreshedReminders = false
        var observedLatestFlag: Boolean? = null

        // Stale Invalid
        executeNightPersist(
            save = { SaveNightResult.Invalid(listOf(ValidationIssue("sleep_latency_min", "bad"))) },
            isLatest = { false },
            onUpdateLocal = { _, latest -> observedLatestFlag = latest },
            onStatus = { statuses.add(it) },
            onClearStatus = { cleared = true },
            onMessage = { messages.add(it) },
            onRefreshReminders = { refreshedReminders = true },
            onRefreshAll = { refreshedAll = true },
        )
        assertTrue(statuses.isEmpty())
        assertTrue(messages.isEmpty())

        // Stale NotFound
        executeNightPersist(
            save = { SaveNightResult.NotFound },
            isLatest = { false },
            onUpdateLocal = { _, latest -> observedLatestFlag = latest },
            onStatus = { statuses.add(it) },
            onClearStatus = { cleared = true },
            onMessage = { messages.add(it) },
            onRefreshReminders = { refreshedReminders = true },
            onRefreshAll = { refreshedAll = true },
        )
        assertFalse(cleared)
        assertFalse(refreshedAll)
        assertTrue(messages.isEmpty())

        // Stale Saved
        executeNightPersist(
            save = { SaveNightResult.Saved(night) },
            isLatest = { false },
            onUpdateLocal = { _, latest -> observedLatestFlag = latest },
            onStatus = { statuses.add(it) },
            onClearStatus = { cleared = true },
            onMessage = { messages.add(it) },
            onRefreshReminders = { refreshedReminders = true },
            onRefreshAll = { refreshedAll = true },
        )
        assertEquals(false, observedLatestFlag)
        assertTrue(statuses.isEmpty())
        assertFalse(refreshedReminders)

        // Stale Exception in SerialDebounceWriter
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val failStarted = CompletableDeferred<Unit>()
            val releaseFail = CompletableDeferred<Unit>()
            val v2Saved = CompletableDeferred<Unit>()
            val staleFailureLatest = mutableListOf<Boolean>()

            val writer = SerialDebounceWriter<String>(
                scope = scope,
                debounceMs = 60_000L,
                persist = { value, _, _ ->
                    if (value == "v1") {
                        failStarted.complete(Unit)
                        releaseFail.await()
                        throw IllegalStateException("boom")
                    }
                    v2Saved.complete(Unit)
                },
                onPersistFailure = { _, _, _, isLatest ->
                    staleFailureLatest.add(isLatest())
                    false
                },
            )
            writer.submit("v1", debounce = false)
            withTimeout(2_000L) { failStarted.await() }
            writer.submit("v2", debounce = false)
            releaseFail.complete(Unit)
            withTimeout(2_000L) { v2Saved.await() }
            assertEquals(listOf(false), staleFailureLatest)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun b2_requeueOnTransientFailure_pausesDrainWithoutTightLoop_andRetriesOnFlushAndRun() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val attempts = AtomicInteger(0)
            val firstAttemptFailed = CompletableDeferred<Unit>()
            val succeeded = mutableListOf<String>()

            val writer = SerialDebounceWriter<String>(
                scope = scope,
                debounceMs = 60_000L,
                persist = { value, _, _ ->
                    if (attempts.incrementAndGet() == 1) {
                        throw IllegalStateException("transient error")
                    }
                    succeeded.add(value)
                },
                onPersistFailure = { _, _, _, isLatest ->
                    firstAttemptFailed.complete(Unit)
                    isLatest()
                },
            )

            writer.submit("draft-1", debounce = false)
            withTimeout(2_000L) { firstAttemptFailed.await() }
            delay(50L)

            assertEquals("must not loop infinitely on failure", 1, attempts.get())
            assertEquals("draft-1", writer.currentPending())

            writer.flushAndRun {}
            assertEquals(2, attempts.get())
            assertEquals(listOf("draft-1"), succeeded)
            assertNull(writer.currentPending())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun b3_exclusiveWorkCommand_doesNotMutatePendingWhenBusy_andPreventsStaleRequeue() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saveStarted = CompletableDeferred<Unit>()
            val releaseSave = CompletableDeferred<Unit>()
            val requeuedOnFailure = mutableListOf<Boolean>()
            val actionBusy = MutableStateFlow(true)
            var currentWork: NightData? = emptyWorkData().copy(notes = "latest")
            var actionCalled = false

            val writer = SerialDebounceWriter<NightData>(
                scope = scope,
                debounceMs = 60_000L,
                persist = { _, _, _ ->
                    saveStarted.complete(Unit)
                    releaseSave.await()
                    throw IllegalStateException("db failed")
                },
                onPersistFailure = { _, _, _, isLatest ->
                    val latest = isLatest()
                    requeuedOnFailure.add(latest)
                    latest
                },
            )

            val initialVersion = writer.submit(currentWork!!, debounce = true)
            assertTrue(writer.hasActiveDebounce())
            assertTrue(writer.hasPending())

            // While actionBusy == true, command must be ignored completely.
            val acceptedWhileBusy = runExclusiveWorkCommand(
                actionBusy = actionBusy,
                scope = scope,
                workWriter = writer,
                readWork = { currentWork },
            ) { actionCalled = true }

            assertFalse(acceptedWhileBusy)
            assertFalse(actionCalled)
            assertEquals(initialVersion, writer.version)
            assertTrue(writer.hasActiveDebounce())
            assertEquals("latest", writer.currentPending()?.notes)

            // Start an in-flight save, then run exclusive command after actionBusy clears.
            writer.flush()
            withTimeout(2_000L) { saveStarted.await() }
            actionBusy.value = false

            val observedWork = CompletableDeferred<NightData?>()
            val accepted = runExclusiveWorkCommand(
                actionBusy = actionBusy,
                scope = scope,
                workWriter = writer,
                readWork = { currentWork },
            ) { work -> observedWork.complete(work) }

            assertTrue(accepted)
            delay(50L)
            assertTrue("version must advance before waiting on in-flight save", writer.version > initialVersion)
            assertNull(writer.currentPending())

            releaseSave.complete(Unit)
            assertEquals("latest", withTimeout(2_000L) { observedWork.await()?.notes })
            assertEquals("stale in-flight failure must see isLatest == false and not requeue", listOf(false), requeuedOnFailure)
            assertNull(writer.currentPending())
        } finally {
            scope.cancel()
        }
    }
}
