// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.recipes.CookingItem
import com.android.sharemate.model.recipes.FakeRecipeCooking
import com.android.sharemate.model.recipes.RecipeDetailFailure
import com.android.sharemate.model.recipes.RecipeDetailRepository
import com.android.sharemate.model.recipes.RecipeDetailResult
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.detailFixture
import java.util.Date
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** "I cooked this" in the recipe details: when it shows and what closes it. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecipeDetailCookingTest {
  private val dispatcher = StandardTestDispatcher()
  private val store = ViewModelStore()
  private val eggs = CookingItem("eggs", "Eggs", "eggs", Date(1_000))
  private val rice = CookingItem("rice", "Rice", "rice", null)
  private val cooking = FakeRecipeCooking(mapOf("12" to listOf(eggs), "13" to listOf(rice)))
  private val invalidations = MutableSharedFlow<Unit>()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After
  fun tearDown() {
    store.clear()
    Dispatchers.resetMain()
  }

  private fun TestScope.detail(
      repository: RecipeDetailRepository = RecipeDetailRepository {
        RecipeDetailResult.Success(detailFixture(it))
      },
  ) =
      RecipeDetailViewModel(repository, invalidations = invalidations, cooking = cooking).also {
        store.put("detail", it)
        runCurrent()
      }

  private fun TestScope.opened(id: String = "12") =
      detail().also {
        it.open(id)
        runCurrent()
        it.startCooking()
        runCurrent()
      }

  @Test
  fun loadedRecipeWithFridgeFoodShowsTheButton() = runTest {
    val vm = detail()
    vm.open("12")
    runCurrent()
    assertTrue(vm.cookingState.value.canCook)
  }

  @Test
  fun noButtonWhileLoading() = runTest {
    val answer = CompletableDeferred<RecipeDetailResult>()
    val vm = detail { answer.await() }
    vm.open("12")
    runCurrent()
    assertEquals(RecipeDetailUiState.Loading, vm.uiState.value)
    assertFalse(vm.cookingState.value.canCook)
    vm.startCooking()
    runCurrent()
    assertNull(vm.cookingState.value.sheet)
  }

  @Test
  fun noButtonOnAnError() = runTest {
    val vm = detail { RecipeDetailResult.Failure(RecipeFailure(RecipeDetailFailure.NETWORK)) }
    vm.open("12")
    runCurrent()
    assertTrue(vm.uiState.value is RecipeDetailUiState.Error)
    assertFalse(vm.cookingState.value.canCook)
  }

  @Test
  fun noButtonWhenTheRecipeUsesNoFridgeFood() = runTest {
    val vm = detail()
    vm.open("99")
    runCurrent()
    assertTrue(vm.uiState.value is RecipeDetailUiState.Success)
    assertFalse(vm.cookingState.value.canCook)
  }

  @Test
  fun sheetActionsSelectConfirmAndDismiss() = runTest {
    val vm = opened()
    assertEquals(setOf("eggs"), vm.cookingState.value.sheet?.selectedIds)
    vm.setCookedItem("eggs", false)
    runCurrent()
    assertEquals(emptySet<String>(), vm.cookingState.value.sheet?.selectedIds)
    vm.dismissCooking()
    runCurrent()
    assertNull(vm.cookingState.value.sheet)
    assertTrue("cancel changes nothing", cooking.eaten.isEmpty())
    vm.startCooking()
    runCurrent()
    vm.confirmCooked()
    runCurrent()
    assertEquals(listOf(setOf("eggs")), cooking.eaten)
    assertEquals(1, vm.cookingState.value.eatenCount)
  }

  @Test
  fun openingAnotherRecipeClosesTheSheetAndClearsTheMessage() = runTest {
    val vm = opened()
    vm.confirmCooked()
    runCurrent()
    assertEquals(1, vm.cookingState.value.eatenCount)
    vm.open("13")
    runCurrent()
    val state = vm.cookingState.value
    assertNull(state.eatenCount)
    assertNull(state.sheet)
    assertTrue(state.canCook)
  }

  @Test
  fun reopeningTheSameRecipeKeepsTheSheet() = runTest {
    val vm = opened()
    vm.open("12")
    runCurrent()
    assertEquals(listOf(eggs), vm.cookingState.value.sheet?.items)
  }

  @Test
  fun leavingClosesTheSheet() = runTest {
    val vm = opened()
    vm.leave()
    runCurrent()
    assertNull(vm.cookingState.value.sheet)
    assertFalse(vm.cookingState.value.canCook)
  }

  @Test
  fun lostAccessClosesTheSheet() = runTest {
    val vm = opened()
    invalidations.emit(Unit)
    runCurrent()
    assertNull(vm.cookingState.value.sheet)
    assertFalse(vm.cookingState.value.canCook)
  }

  @Test
  fun anAccessFailureClosesAnOpenSheet() = runTest {
    var fail = false
    val vm = detail {
      if (fail) RecipeDetailResult.Failure(RecipeFailure(RecipeDetailFailure.ACCESS))
      else RecipeDetailResult.Success(detailFixture(it))
    }
    vm.open("12")
    runCurrent()
    vm.startCooking()
    runCurrent()
    fail = true
    vm.connectivityChanged(false)
    vm.connectivityChanged(true)
    runCurrent()
    assertEquals(
        "the sheet outlives the offline error", listOf(eggs), vm.cookingState.value.sheet?.items)
    vm.retry()
    runCurrent()
    assertEquals(RecipeDetailFailure.ACCESS, (vm.uiState.value as RecipeDetailUiState.Error).reason)
    assertNull(vm.cookingState.value.sheet)
  }

  @Test
  fun goingOfflineKeepsAnOpenSheetThatCanStillConfirm() = runTest {
    val vm = opened()
    vm.connectivityChanged(false)
    runCurrent()
    assertTrue(vm.uiState.value is RecipeDetailUiState.Error)
    assertEquals(listOf(eggs), vm.cookingState.value.sheet?.items)
    vm.confirmCooked()
    runCurrent()
    assertEquals(listOf(setOf("eggs")), cooking.eaten)
  }
}
