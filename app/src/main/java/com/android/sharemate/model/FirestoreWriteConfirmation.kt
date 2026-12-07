// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model

import com.google.android.gms.tasks.Task
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred

/** Message of the error reported when the SDK cancels a write without giving a reason. */
internal const val WRITE_CANCELLED_MESSAGE = "Write cancelled"

/**
 * The server's answer to a write the Firestore SDK has already queued: success once the server
 * accepts it, or the error it was refused with. It may stay pending as long as the device is
 * offline. Nothing waits for it here, so the caller decides whether to observe it; cancelling a
 * caller that awaits it does not cancel the write, which the SDK keeps in its queue.
 */
internal fun <T> Task<T>.serverConfirmation(): Deferred<Result<Unit>> {
  val confirmation = CompletableDeferred<Result<Unit>>()
  addOnCompleteListener(Executor { it.run() }) { completed ->
    confirmation.complete(
        if (completed.isSuccessful) Result.success(Unit)
        else Result.failure(completed.exception ?: IllegalStateException(WRITE_CANCELLED_MESSAGE)))
  }
  return confirmation
}
