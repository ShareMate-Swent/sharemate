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

  private suspend fun explain(write: RefusedWrite) = explainer.explain(ITEM_ID, write)

  @Test
  fun everyReadOutcomeGivesItsReasonForAnEditAndForAStatusWrite() = runTest {
    val failed = ItemServerRead.Failed(IOException("offline"))
    val cases =
        listOf(
            // read, reason for an edit, reason for a status write
            Triple(ItemServerRead.Missing, RefusalReason.DELETED, RefusalReason.DELETED),
            Triple(
                ItemServerRead.AccessDenied,
                RefusalReason.NO_LONGER_SHARED,
                RefusalReason.NO_LONGER_SHARED),
            // The rules accept an edit of a finished item, so only a status write is explained.
            Triple(
                ItemServerRead.Found(ItemStatus.EATEN),
                RefusalReason.EDIT_NOT_SYNCED,
                RefusalReason.ALREADY_EATEN),
            Triple(
                ItemServerRead.Found(ItemStatus.DISCARDED),
                RefusalReason.EDIT_NOT_SYNCED,
                RefusalReason.ALREADY_DISCARDED),
            Triple(
                ItemServerRead.Found(ItemStatus.ACTIVE),
                RefusalReason.EDIT_NOT_SYNCED,
                RefusalReason.STATUS_NOT_SYNCED),
            Triple(
                ItemServerRead.Found(null),
                RefusalReason.EDIT_NOT_SYNCED,
                RefusalReason.STATUS_NOT_SYNCED),
            Triple(failed, RefusalReason.EDIT_NOT_SYNCED, RefusalReason.STATUS_NOT_SYNCED))

    for ((read, edit, status) in cases) {
      items.serverRead = read
      assertEquals("$read", edit, explain(RefusedWrite.EDIT))
      assertEquals("$read", status, explain(RefusedWrite.STATUS))
    }
  }

  @Test
  fun aRepositoryThatThrowsGivesTheGenericReasonButCancellationIsNeverSwallowed() = runTest {
    items.serverReadException = IOException("broken")
    assertEquals(RefusalReason.EDIT_NOT_SYNCED, explain(RefusedWrite.EDIT))
    assertEquals(RefusalReason.STATUS_NOT_SYNCED, explain(RefusedWrite.STATUS))

    items.serverReadException = CancellationException("Caller cancelled")
    val rethrown =
        try {
          explain(RefusedWrite.EDIT)
          false
        } catch (_: CancellationException) {
          true
        }
    assertTrue(rethrown)
  }

  @Test
  fun theItemIsReadOnceAndNothingIsResent() = runTest {
    items.serverRead = ItemServerRead.Failed(IOException("offline"))

    explain(RefusedWrite.STATUS)

    assertEquals(listOf(ITEM_ID), items.serverReadItemIds)
    assertTrue(items.statusChanges.isEmpty() && items.edits.isEmpty())
  }

  @Test
  fun theBoundIsUsedJustBeforeAndIsTooLateAtAndAfter() = runTest {
    items.serverRead = ItemServerRead.Missing
    for ((delay, expected) in
        listOf(
            BOUND_MS - 1 to RefusalReason.DELETED,
            BOUND_MS to RefusalReason.EDIT_NOT_SYNCED,
            BOUND_MS + 1 to RefusalReason.EDIT_NOT_SYNCED)) {
      items.serverReadDelayMs = delay
      val start = currentTime

      assertEquals("delay $delay", expected, explain(RefusedWrite.EDIT))
      assertEquals(minOf(delay, BOUND_MS), currentTime - start)
    }
  }

  @Test
  fun aReadThatNeverAnswersGivesTheGenericReasonAtTheBoundAndNotBefore() = runTest {
    items.serverReadGate = CompletableDeferred()

    val reason = async { explain(RefusedWrite.STATUS) }
    advanceTimeBy(BOUND_MS - 1)
    runCurrent()
    assertFalse(reason.isCompleted)
    advanceTimeBy(1)
    runCurrent()

    assertEquals(RefusalReason.STATUS_NOT_SYNCED, reason.await())
  }

  @Test
  fun theProductionBoundIsFiveSeconds() {
    assertEquals(5_000L, REFUSAL_READ_TIMEOUT_MS)
  }
}
