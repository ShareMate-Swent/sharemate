// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.item

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ITEM_ID = "item-1"
private const val BOUND_MS = 5_000L

/** Checks the reason given for every outcome of the one server read (policy 2.5). */
@OptIn(ExperimentalCoroutinesApi::class)
class RefusedWriteExplainerTest {
  private val items = FakeItemRepository()
  private val explainer = RefusedWriteExplainer(items, BOUND_MS)

  private suspend fun explain(read: ItemServerRead, write: RefusedWrite): RefusalReason {
    items.serverRead = read
    return explainer.explain(ITEM_ID, write)
  }

  @Test
  fun aMissingItemIsDeletedForAnEditAndForAStatusWrite() = runTest {
    assertEquals(RefusalReason.DELETED, explain(ItemServerRead.Missing, RefusedWrite.EDIT))
    assertEquals(RefusalReason.DELETED, explain(ItemServerRead.Missing, RefusedWrite.STATUS))
  }

  @Test
  fun aDeniedReadIsNoLongerSharedForAnEditAndForAStatusWrite() = runTest {
    assertEquals(
        RefusalReason.NO_LONGER_SHARED, explain(ItemServerRead.AccessDenied, RefusedWrite.EDIT))
    assertEquals(
        RefusalReason.NO_LONGER_SHARED, explain(ItemServerRead.AccessDenied, RefusedWrite.STATUS))
  }

  @Test
  fun aTerminalStatusNamesTheStoredStatusForAStatusWrite() = runTest {
    assertEquals(
        RefusalReason.ALREADY_EATEN,
        explain(ItemServerRead.Found(ItemStatus.EATEN), RefusedWrite.STATUS))
    assertEquals(
        RefusalReason.ALREADY_DISCARDED,
        explain(ItemServerRead.Found(ItemStatus.DISCARDED), RefusedWrite.STATUS))
  }

  @Test
  fun aTerminalStatusDoesNotExplainARefusedEdit() = runTest {
    // The rules accept an edit of a finished item, so a refused edit has another cause.
    assertEquals(
        RefusalReason.EDIT_NOT_SYNCED,
        explain(ItemServerRead.Found(ItemStatus.EATEN), RefusedWrite.EDIT))
    assertEquals(
        RefusalReason.EDIT_NOT_SYNCED,
        explain(ItemServerRead.Found(ItemStatus.DISCARDED), RefusedWrite.EDIT))
  }

  @Test
  fun anActiveOrUnknownStatusGivesTheGenericReasonOfTheWrite() = runTest {
    for (status in listOf(ItemStatus.ACTIVE, null)) {
      assertEquals(
          RefusalReason.STATUS_NOT_SYNCED,
          explain(ItemServerRead.Found(status), RefusedWrite.STATUS))
      assertEquals(
          RefusalReason.EDIT_NOT_SYNCED, explain(ItemServerRead.Found(status), RefusedWrite.EDIT))
    }
  }

  @Test
  fun aFailedReadGivesTheGenericReasonOfTheWrite() = runTest {
    val failed = ItemServerRead.Failed(IOException("offline"))

    assertEquals(RefusalReason.EDIT_NOT_SYNCED, explain(failed, RefusedWrite.EDIT))
    assertEquals(RefusalReason.STATUS_NOT_SYNCED, explain(failed, RefusedWrite.STATUS))
  }

  @Test
  fun aRepositoryThatThrowsGivesTheGenericReason() = runTest {
    items.serverReadException = IOException("broken")

    assertEquals(RefusalReason.EDIT_NOT_SYNCED, explainer.explain(ITEM_ID, RefusedWrite.EDIT))
    assertEquals(RefusalReason.STATUS_NOT_SYNCED, explainer.explain(ITEM_ID, RefusedWrite.STATUS))
  }

  @Test
  fun cancellationOfTheCallerIsNeverSwallowed() = runTest {
    items.serverReadException = CancellationException("Caller cancelled")

    val rethrown =
        try {
          explainer.explain(ITEM_ID, RefusedWrite.EDIT)
          false
        } catch (_: CancellationException) {
          true
        }

    assertTrue(rethrown)
  }

  @Test
  fun theItemIsReadOnceAndNeverRetried() = runTest {
    items.serverRead = ItemServerRead.Failed(IOException("offline"))

    explainer.explain(ITEM_ID, RefusedWrite.STATUS)

    assertEquals(listOf(ITEM_ID), items.serverReadItemIds)
    assertTrue(items.statusChanges.isEmpty() && items.edits.isEmpty())
  }

  @Test
  fun aReadThatAnswersJustBeforeTheBoundIsUsed() = runTest {
    items.serverRead = ItemServerRead.Missing
    items.serverReadDelayMs = BOUND_MS - 1

    assertEquals(RefusalReason.DELETED, explainer.explain(ITEM_ID, RefusedWrite.EDIT))
    assertEquals(BOUND_MS - 1, currentTime)
  }

  @Test
  fun aReadThatAnswersAtTheBoundIsTooLate() = runTest {
    items.serverRead = ItemServerRead.Missing
    items.serverReadDelayMs = BOUND_MS

    assertEquals(RefusalReason.EDIT_NOT_SYNCED, explainer.explain(ITEM_ID, RefusedWrite.EDIT))
    assertEquals(BOUND_MS, currentTime)
  }

  @Test
  fun aReadThatAnswersAfterTheBoundGivesTheGenericReason() = runTest {
    items.serverRead = ItemServerRead.Missing
    items.serverReadDelayMs = BOUND_MS + 1

    assertEquals(RefusalReason.EDIT_NOT_SYNCED, explainer.explain(ITEM_ID, RefusedWrite.EDIT))
    assertEquals(BOUND_MS, currentTime)
  }

  @Test
  fun aReadThatNeverAnswersGivesTheGenericReasonAtTheBoundAndNotBefore() = runTest {
    items.serverReadGate = CompletableDeferred()

    val reason = async { explainer.explain(ITEM_ID, RefusedWrite.STATUS) }
    advanceTimeBy(BOUND_MS - 1)
    runCurrent()
    assertFalse(reason.isCompleted)
    advanceTimeBy(1)
    runCurrent()

    assertEquals(RefusalReason.STATUS_NOT_SYNCED, reason.await())
    assertEquals(listOf(ITEM_ID), items.serverReadItemIds)
  }

  @Test
  fun theProductionBoundIsFiveSeconds() {
    assertEquals(5_000L, REFUSAL_READ_TIMEOUT_MS)
  }
}
