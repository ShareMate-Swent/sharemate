// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.staging.StagedItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpenseRecordingsTest {
  private val receipt =
      InventorySubmission(
          "12345678-1234-1234-1234-123456789abc",
          "alice",
          "home",
          listOf(StagedItem("milk", "Milk", 1, 300)))

  @Test
  fun anAttemptOutlivesItsAwaiterAndIsJoinedWhileRunning() = runTest {
    val recordings = ExpenseRecordings(backgroundScope)
    val gate = CompletableDeferred<Unit>()
    var runs = 0
    val record: suspend () -> InventorySubmission = {
      runs++
      gate.await()
      receipt
    }
    val first = recordings.start(receipt.id, record)
    val awaiter = launch { first.await() }
    runCurrent()
    awaiter.cancel()
    runCurrent()
    val joined = recordings.start(receipt.id, record)
    assertSame(first, joined)
    assertSame(first, recordings.running(receipt.id))
    gate.complete(Unit)
    runCurrent()
    assertEquals(receipt, joined.await())
    assertEquals(1, runs)
    assertNull(recordings.running(receipt.id))
  }

  @Test
  fun aFinishedAttemptIsNotReusedAndOtherReceiptsRunApart() = runTest {
    val recordings = ExpenseRecordings(backgroundScope)
    var runs = 0
    val first = recordings.start(receipt.id) { receipt.also { runs++ } }
    runCurrent()
    assertTrue(first.isCompleted)
    val second = recordings.start(receipt.id) { receipt.also { runs++ } }
    runCurrent()
    val gate = CompletableDeferred<Unit>()
    val running = recordings.start(receipt.id + "-other") { gate.await().let { receipt } }
    val third = recordings.start(receipt.id) { receipt.also { runs++ } }
    runCurrent()
    assertNotSame(first, second)
    assertNotSame(running, third)
    assertTrue(running.isActive)
    assertTrue(second.isCompleted && third.isCompleted)
    assertEquals(3, runs)
    gate.complete(Unit)
  }
}
