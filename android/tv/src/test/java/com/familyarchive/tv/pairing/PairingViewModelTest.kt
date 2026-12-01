package com.familyarchive.tv.pairing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PairingViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    /** Each attempt shows a numbered code, then waits until [outcome] completes or it is cancelled. */
    private val attempts = mutableListOf<String>()
    private var cancelled = 0
    private var outcome = CompletableDeferred<PairingState?>()
    private var paired = false

    private val vm = PairingViewModel(
        pair = { url, onState ->
            attempts += url
            onState(PairingState.ShowCode("code${attempts.size}", Instant.EPOCH, renewed = false))
            try {
                when (val end = outcome.await()) {
                    PairingState.Paired -> { onState(end); true }
                    null -> awaitCancellation()
                    else -> { onState(end); false }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled++
                throw e
            }
        },
        onPaired = { paired = true },
    )

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }

    @After fun tearDown() { Dispatchers.resetMain() }

    private fun TestScope.code() = (vm.state.value as PairingState.ShowCode).code

    @Test
    fun pauseStopsPollingAndResumeRequestsAFreshCode() = runTest(dispatcher) {
        vm.start(" https://archive.example ")
        advanceUntilIdle()
        assertEquals("code1", code())

        vm.pause()
        advanceUntilIdle()
        assertEquals(1, cancelled)
        assertEquals(PairingState.Requesting, vm.state.value)

        vm.resume()
        advanceUntilIdle()
        assertEquals(listOf("https://archive.example", "https://archive.example"), attempts)
        assertEquals("code2", code())

        outcome.complete(PairingState.Paired)
        advanceUntilIdle()
        assertTrue(paired)
    }

    @Test
    fun resumeWithoutPauseDoesNothing() = runTest(dispatcher) {
        vm.resume()
        advanceUntilIdle()
        assertEquals(PairingState.EnterServer(DEFAULT_SERVER_URL), vm.state.value)

        vm.start("https://a")
        advanceUntilIdle()
        vm.resume()
        advanceUntilIdle()
        assertEquals(1, attempts.size)
        assertEquals(0, cancelled)
    }

    @Test
    fun pauseOutsidePollingIsIgnored() = runTest(dispatcher) {
        vm.pause()
        vm.resume()
        advanceUntilIdle()
        assertTrue(attempts.isEmpty())
        assertEquals(PairingState.EnterServer(DEFAULT_SERVER_URL), vm.state.value)
    }

    @Test
    fun expiredAfterRenewalCapWaitsForTheUserThenRetries() = runTest(dispatcher) {
        vm.start("https://a")
        outcome.complete(PairingState.CodeExpired)
        advanceUntilIdle()
        assertEquals(PairingState.CodeExpired, vm.state.value)
        assertFalse(paired)

        // Going to background and back must not silently start a new pairing.
        vm.pause()
        vm.resume()
        advanceUntilIdle()
        assertEquals(1, attempts.size)
        assertEquals(PairingState.CodeExpired, vm.state.value)

        outcome = CompletableDeferred()
        vm.retry()
        advanceUntilIdle()
        assertEquals(2, attempts.size)
        assertEquals("code2", code())
    }
}
