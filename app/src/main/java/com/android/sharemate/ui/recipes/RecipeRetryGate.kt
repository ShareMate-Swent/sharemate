// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.recipes.RecipeClock
import com.android.sharemate.model.recipes.RecipeFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A timer only enables an explicit action. It never retries a provider request. */
internal class RecipeRetryGate(private val scope: CoroutineScope, private val clock: RecipeClock) {
  private val remaining = MutableStateFlow(0L)
  val remainingMillis = remaining.asStateFlow()
  private var timer: Job? = null
  private var deadline = 0L

  fun accept(error: RecipeFailure?) {
    timer?.cancel()
    deadline = clock.elapsedTimeMillis() + (error?.retryAfterMillis ?: 0L)
    remaining.value = (deadline - clock.elapsedTimeMillis()).coerceAtLeast(0)
    if (remaining.value > 0)
        timer =
            scope.launch {
              while (remaining.value > 0) {
                delay(minOf(1000L, remaining.value))
                remaining.value = (deadline - clock.elapsedTimeMillis()).coerceAtLeast(0)
              }
            }
  }

  fun permits(error: RecipeFailure): Boolean =
      error.offersRetry && clock.elapsedTimeMillis() >= deadline
}
