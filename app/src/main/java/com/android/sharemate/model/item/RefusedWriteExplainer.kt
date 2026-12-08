// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.item

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "RefusedWriteExplainer"
private const val READ_FAILED_MESSAGE = "Could not read the item to explain a refused write"
private const val READ_TIMED_OUT_MESSAGE = "Reading the item to explain a refused write timed out"

/** How long the single server read of [RefusedWriteExplainer] may take, in milliseconds. */
const val REFUSAL_READ_TIMEOUT_MS = 5_000L

/**
 * Names the reason after the server refused an item write (policy 2.5).
 *
 * It reads the item from the server once, bounded by [readTimeoutMs] so an offline read never waits
 * for the network, and never retries. Nothing is re-sent. It does not apply to the creation of an
 * item: an item that was never created would wrongly read as deleted.
 *
 * @property items Where the single server read goes through.
 * @property readTimeoutMs The longest the read may take before the generic reason is used.
 */
class RefusedWriteExplainer(
    private val items: ItemRepository,
    private val readTimeoutMs: Long,
) {
  /**
   * Returns why the [write] of [itemId] was refused. A failed or timed-out read gives the generic
   * reason of that [write]. It never throws, apart from cancellation of the caller.
   */
  suspend fun explain(itemId: String, write: RefusedWrite): RefusalReason =
      when (val read = readOnce(itemId)) {
        ItemServerRead.Missing -> RefusalReason.DELETED
        ItemServerRead.AccessDenied -> RefusalReason.NO_LONGER_SHARED
        is ItemServerRead.Found -> reasonForStatus(read.status, write)
        is ItemServerRead.Failed -> {
          Log.w(TAG, READ_FAILED_MESSAGE, read.cause)
          generic(write)
        }
      }

  private suspend fun readOnce(itemId: String): ItemServerRead {
    val read =
        try {
          withTimeoutOrNull(readTimeoutMs) { items.readItemFromServer(itemId) }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (failure: Exception) {
          ItemServerRead.Failed(failure)
        }
    return read ?: ItemServerRead.Failed(IllegalStateException(READ_TIMED_OUT_MESSAGE))
  }

  // Only a refused status write is explained by a finished item: the rules accept an edit of one.
  private fun reasonForStatus(status: ItemStatus?, write: RefusedWrite): RefusalReason =
      when {
        write != RefusedWrite.STATUS -> generic(write)
        status == ItemStatus.EATEN -> RefusalReason.ALREADY_EATEN
        status == ItemStatus.DISCARDED -> RefusalReason.ALREADY_DISCARDED
        else -> generic(write)
      }

  private fun generic(write: RefusedWrite): RefusalReason =
      when (write) {
        RefusedWrite.EDIT -> RefusalReason.EDIT_NOT_SYNCED
        RefusedWrite.STATUS -> RefusalReason.STATUS_NOT_SYNCED
      }
}
