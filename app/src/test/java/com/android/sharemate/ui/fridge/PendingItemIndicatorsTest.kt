// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.ui.SYNC_INDICATOR_DELAY_MS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies the delayed per-item state and cancellation boundaries. */
@OptIn(ExperimentalCoroutinesApi::class)
class PendingItemIndicatorsTest {
  @Test
  fun pendingAppearsAtDelayAndConfirmationClearsIt() = runTest {
    val indicators = PendingItemIndicators(backgroundScope) { testScheduler.currentTime }
    indicators.observe("one")
    indicators.update(setOf("one"))
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS - 1)
    runCurrent()
    assertTrue(indicators.visibleIds.value.isEmpty())
    advanceTimeBy(1)
    runCurrent()
    assertEquals(setOf("one"), indicators.visibleIds.value)
    indicators.update(emptySet())
    assertTrue(indicators.visibleIds.value.isEmpty())
  }

  @Test
  fun fastConfirmationAndRejectionNeverShowAnIndicator() = runTest {
    val indicators = PendingItemIndicators(backgroundScope) { testScheduler.currentTime }
    indicators.observe("one")
    indicators.update(setOf("one"))
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS - 1)
    indicators.update(emptySet())
    advanceTimeBy(1)
    runCurrent()
    assertTrue(indicators.visibleIds.value.isEmpty())
  }

  @Test
  fun itemsHaveIndependentTimersAndLeavingCardCancelsItsTimer() = runTest {
    val indicators = PendingItemIndicators(backgroundScope) { testScheduler.currentTime }
    indicators.update(setOf("one"))
    indicators.observe("one")
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS / 2)
    indicators.update(setOf("one", "two"))
    indicators.observe("two")
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS - SYNC_INDICATOR_DELAY_MS / 2)
    runCurrent()
    assertEquals(setOf("one"), indicators.visibleIds.value)
    indicators.unobserve("two")
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
    runCurrent()
    assertEquals(setOf("one"), indicators.visibleIds.value)
    indicators.unobserve("one")
    assertTrue(indicators.visibleIds.value.isEmpty())
  }

  @Test
  fun returningCardShowsAnOldPendingWriteImmediately() = runTest {
    val indicators = PendingItemIndicators(backgroundScope) { testScheduler.currentTime }
    indicators.update(setOf("one"))
    indicators.observe("one")
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
    runCurrent()
    assertEquals(setOf("one"), indicators.visibleIds.value)

    indicators.unobserve("one")
    assertTrue(indicators.visibleIds.value.isEmpty())
    indicators.observe("one")
    assertEquals(setOf("one"), indicators.visibleIds.value)
  }
}
