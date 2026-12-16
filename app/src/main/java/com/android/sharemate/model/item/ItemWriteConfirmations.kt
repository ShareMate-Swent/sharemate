// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.launch

/** Tracks process-local write confirmations in the owning ViewModel's main scope. */
internal class ItemWriteConfirmations(private val scope: CoroutineScope) {
  private val confirmationHandlers = mutableMapOf<Any, DisposableHandle?>()

  /** Observes a queued write without keeping a waiting coroutine while offline. */
  fun track(
      write: ItemWrite.Queued,
      onComplete: () -> Unit = {},
      onSuccess: suspend () -> Unit = {},
      onFailure: () -> Unit,
  ) {
    val operation = Any()
    confirmationHandlers[operation] = null
    val handler =
        write.confirmation.invokeOnCompletion { cause ->
          scope.launch {
            confirmationHandlers.remove(operation)?.dispose()
            if (cause !is CancellationException) {
              val result =
                  try {
                    write.confirmation.await()
                  } catch (cancelled: CancellationException) {
                    throw cancelled
                  } catch (_: Exception) {
                    null
                  }
              if (result == null || result.isFailure) {
                onFailure()
              } else {
                onSuccess()
              }
            }
            onComplete()
          }
        }
    if (operation in confirmationHandlers) confirmationHandlers[operation] = handler
    else handler.dispose()
  }

  /** Detaches every outstanding completion handler when the owner is cleared. */
  fun clear() {
    confirmationHandlers.values.forEach { it?.dispose() }
    confirmationHandlers.clear()
  }
}
