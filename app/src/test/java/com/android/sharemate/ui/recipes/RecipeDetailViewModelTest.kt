// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.recipes.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeDetailViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private val store = ViewModelStore()

  @Before fun setup() = Dispatchers.setMain(dispatcher)

  @After
  fun cleanup() {
    store.clear()
    Dispatchers.resetMain()
  }

  private fun model(repo: RecipeDetailRepository) =
      RecipeDetailViewModel(repo).also { store.put("detail", it) }

  @Test
  fun successAndDuplicateOpenRetainTheSelectedDetailWithoutRequests() = runTest {
    var calls = 0
    val vm = model { id ->
      calls++
      RecipeDetailResult.Success(detailFixture(id))
    }
    assertEquals(RecipeDetailUiState.Loading, vm.uiState.value)
    vm.open("12")
    vm.open("12")
    vm.retry()
    assertTrue(vm.uiState.value is RecipeDetailUiState.Success)
    assertEquals(1, calls)
    vm.open("13")
    assertEquals("13", (vm.uiState.value as RecipeDetailUiState.Success).recipe.id)
    assertEquals(2, calls)
  }

  @Test
  fun repeatedRetriesAreCoalescedAndOnlyTheFailedDetailIsRetried() = runTest {
    var calls = 0
    val pending = CompletableDeferred<RecipeDetailResult>()
    val ids = mutableListOf<String>()
    val vm = model { id ->
      ids += id
      if (++calls == 1) RecipeDetailResult.Failure(RecipeDetailFailure.OFFLINE) else pending.await()
    }
    vm.open("12")
    vm.open("12")
    assertEquals(1, calls)
    vm.retry()
    vm.retry()
    vm.open("12")
    assertEquals(2, calls)
    pending.complete(RecipeDetailResult.Success(detailFixture()))
    runCurrent()
    assertTrue(vm.uiState.value is RecipeDetailUiState.Success)
    assertEquals(listOf("12", "12"), ids)
    for (reason in RecipeDetailFailure.entries.filterNot { it.retryable }) {
      var deniedCalls = 0
      val denied = model {
        deniedCalls++
        RecipeDetailResult.Failure(reason)
      }
      denied.open("12")
      denied.retry()
      assertEquals(1, deniedCalls)
    }
  }

  @Test
  fun changingIdentityAndLeavingRejectNonCooperativeResponses() = runTest {
    val old = CompletableDeferred<RecipeDetailResult>()
    val fresh = CompletableDeferred<RecipeDetailResult>()
    val vm = model { id ->
      if (id == "12") withContext(NonCancellable) { old.await() } else fresh.await()
    }
    vm.open("12")
    vm.open("13")
    fresh.complete(RecipeDetailResult.Success(detailFixture("13")))
    runCurrent()
    val current = vm.uiState.value
    old.complete(RecipeDetailResult.Success(detailFixture()))
    runCurrent()
    assertEquals(current, vm.uiState.value)
    val late = CompletableDeferred<RecipeDetailResult>()
    val departed = model { withContext(NonCancellable) { late.await() } }
    departed.open("12")
    departed.leave()
    late.complete(RecipeDetailResult.Success(detailFixture()))
    runCurrent()
    assertEquals(RecipeDetailUiState.NotLoaded, departed.uiState.value)
  }

  @Test
  fun teardownCancelsPendingWorkAndWrongIdentityOrThrownFailuresAreSafe() = runTest {
    var cancelled = false
    val vm = model {
      try {
        awaitCancellation()
      } finally {
        cancelled = true
      }
    }
    vm.open("12")
    store.clear()
    runCurrent()
    assertTrue(cancelled)
    val wrong = model { RecipeDetailResult.Success(detailFixture("13")) }
    wrong.open("12")
    assertEquals(RecipeDetailUiState.Error(RecipeDetailFailure.MALFORMED), wrong.uiState.value)
    val throwing = model { throw IllegalStateException("private") }
    throwing.open("12")
    assertEquals(RecipeDetailUiState.Error(RecipeDetailFailure.UNKNOWN), throwing.uiState.value)
    val cancellation = model { throw CancellationException("cancel") }
    cancellation.open("12")
    runCurrent()
    assertEquals(RecipeDetailUiState.NotLoaded, cancellation.uiState.value)
  }
}
