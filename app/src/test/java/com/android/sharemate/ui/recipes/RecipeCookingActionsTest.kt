// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.recipes.CookingItem
import com.android.sharemate.model.recipes.FakeRecipeCooking
import com.android.sharemate.model.recipes.RecipeCooking
import java.util.Date
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "I cooked this" state: button, sheet, selection, confirmation and its messages. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecipeCookingActionsTest {
  private val eggs = CookingItem("eggs-1", "Eggs", "eggs", Date(1_000))
  private val laterEggs = CookingItem("eggs-2", "Eggs", "eggs", Date(5_000))
  private val milk = CookingItem("milk", "Milk", "milk", null)
  private val loaded = MutableStateFlow<String?>("soup")

  private fun TestScope.actions(cooking: RecipeCooking) =
      RecipeCookingActions(backgroundScope, cooking, loaded).also { runCurrent() }

  private fun fake() = FakeRecipeCooking(mapOf("soup" to listOf(eggs, laterEggs, milk)))

  private fun TestScope.opened(cooking: RecipeCooking = fake()) =
      actions(cooking).also {
        it.start()
        runCurrent()
      }

  /** Cooking whose writes return [writes] and whose items never change on their own. */
  private class ScriptedCooking(
      private val items: Map<String, List<CookingItem>>,
      private val writes: Map<String, ItemWrite>,
  ) : RecipeCooking {
    val marked = mutableListOf<Collection<String>>()

    override fun usedItems(recipeId: String): Flow<List<CookingItem>> =
        flowOf(items[recipeId].orEmpty())

    override fun markEaten(itemIds: Collection<String>): Map<String, ItemWrite> {
      marked += itemIds
      return itemIds.associateWith { writes.getValue(it) }
    }
  }

  @Test
  fun buttonShowsOnlyForALoadedRecipeThatUsesFridgeFood() = runTest {
    val cooking = FakeRecipeCooking(mapOf("soup" to listOf(eggs), "salad" to emptyList()))
    val actions = actions(cooking)
    assertTrue(actions.state.value.canCook)
    loaded.value = "salad"
    runCurrent()
    assertFalse(actions.state.value.canCook)
    loaded.value = null
    runCurrent()
    assertFalse(actions.state.value.canCook)
    actions.start()
    runCurrent()
    assertNull(actions.state.value.sheet)
  }

  @Test
  fun startPreselectsTheSoonestItemOfEachIngredient() = runTest {
    val state = opened().state.value
    assertEquals(listOf(eggs, laterEggs, milk), state.sheet?.items)
    assertEquals(setOf("eggs-1", "milk"), state.sheet?.selectedIds)
    assertFalse("the button hides behind the open sheet", state.canCook)
  }

  @Test
  fun startWhileOpenKeepsTheUsersSelection() = runTest {
    val actions = opened()
    actions.toggle("milk", false)
    actions.start()
    runCurrent()
    assertEquals(setOf("eggs-1"), actions.state.value.sheet?.selectedIds)
  }

  @Test
  fun toggleSelectsAndUnselectsListedItemsOnly() = runTest {
    val actions = opened()
    actions.toggle("eggs-2", true)
    actions.toggle("milk", false)
    actions.toggle("unknown", true)
    runCurrent()
    assertEquals(setOf("eggs-1", "eggs-2"), actions.state.value.sheet?.selectedIds)
  }

  @Test
  fun toggleWhileClosedIsIgnored() = runTest {
    val actions = actions(fake())
    actions.toggle("eggs-1", true)
    actions.start()
    runCurrent()
    assertEquals(setOf("eggs-1", "milk"), actions.state.value.sheet?.selectedIds)
  }

  @Test
  fun nothingSelectedDisablesConfirmationAndSendsNothing() = runTest {
    val cooking = fake()
    val actions = opened(cooking)
    actions.toggle("eggs-1", false)
    actions.toggle("milk", false)
    runCurrent()
    assertFalse(actions.state.value.sheet!!.canConfirm)
    actions.confirm()
    runCurrent()
    assertTrue(cooking.eaten.isEmpty())
    assertTrue("the sheet stays open", actions.state.value.sheet != null)
  }

  @Test
  fun confirmMarksOnlyTheSelectedItemsClosesAndCountsThem() = runTest {
    val cooking = fake()
    val actions = opened(cooking)
    actions.toggle("milk", false)
    actions.confirm()
    runCurrent()
    assertEquals(listOf(setOf("eggs-1")), cooking.eaten)
    val state = actions.state.value
    assertNull(state.sheet)
    assertEquals(1, state.eatenCount)
    assertTrue(state.notEatenNames.isEmpty())
    assertTrue("the remaining eggs keep the button", state.canCook)
  }

  @Test
  fun confirmWhileClosedSendsNothing() = runTest {
    val cooking = fake()
    val actions = actions(cooking)
    actions.confirm()
    runCurrent()
    assertTrue(cooking.eaten.isEmpty())
    assertNull(actions.state.value.eatenCount)
  }

  @Test
  fun itemEatenElsewhereLeavesTheListAndIsNeverSent() = runTest {
    val cooking = fake()
    val actions = opened(cooking)
    cooking.items.value = mapOf("soup" to listOf(laterEggs, milk))
    runCurrent()
    val sheet = actions.state.value.sheet!!
    assertEquals(listOf(laterEggs, milk), sheet.items)
    assertEquals(setOf("milk"), sheet.selectedIds)
    actions.confirm()
    runCurrent()
    assertEquals(listOf(setOf("milk")), cooking.eaten)
  }

  @Test
  fun allFoodEatenElsewhereLeavesAnEmptySheetThatCannotConfirm() = runTest {
    val cooking = fake()
    val actions = opened(cooking)
    cooking.items.value = mapOf("soup" to emptyList())
    runCurrent()
    val sheet = actions.state.value.sheet!!
    assertTrue(sheet.items.isEmpty())
    assertFalse(sheet.canConfirm)
  }

  @Test
  fun rejectedItemsAreNamedAndNotCounted() = runTest {
    val cooking = fake().apply { rejected += "milk" }
    val actions = opened(cooking)
    actions.confirm()
    runCurrent()
    assertEquals(1, actions.state.value.eatenCount)
    assertEquals(listOf("Milk"), actions.state.value.notEatenNames)
  }

  @Test
  fun everyItemRejectedShowsNoCount() = runTest {
    val cooking = fake().apply { rejected += setOf("eggs-1", "milk") }
    val actions = opened(cooking)
    actions.confirm()
    runCurrent()
    assertNull(actions.state.value.eatenCount)
    assertEquals(listOf("Eggs", "Milk"), actions.state.value.notEatenNames)
  }

  @Test
  fun aWriteMissingFromTheResultIsReportedAsNotEaten() = runTest {
    val cooking =
        object : RecipeCooking {
          override fun usedItems(recipeId: String) = flowOf(listOf(milk))

          override fun markEaten(itemIds: Collection<String>) = emptyMap<String, ItemWrite>()
        }
    val actions = opened(cooking)
    actions.confirm()
    runCurrent()
    assertNull(actions.state.value.eatenCount)
    assertEquals(listOf("Milk"), actions.state.value.notEatenNames)
  }

  @Test
  fun aServerRefusalIsReportedWhenItArrives() = runTest {
    val eggsAnswer = CompletableDeferred<Result<Unit>>()
    val milkAnswer = CompletableDeferred<Result<Unit>>()
    val cooking =
        ScriptedCooking(
            mapOf("soup" to listOf(eggs, milk)),
            mapOf("eggs-1" to ItemWrite.Queued(eggsAnswer), "milk" to ItemWrite.Queued(milkAnswer)))
    val actions = opened(cooking)
    actions.confirm()
    runCurrent()
    assertEquals(2, actions.state.value.eatenCount)
    assertTrue("pending answers are not refusals", actions.state.value.notEatenNames.isEmpty())
    eggsAnswer.complete(Result.success(Unit))
    milkAnswer.complete(Result.failure(IllegalStateException("denied")))
    runCurrent()
    assertEquals(listOf("Milk"), actions.state.value.notEatenNames)
    assertEquals(listOf(listOf("eggs-1", "milk")), cooking.marked)
  }

  @Test
  fun aConfirmationThatFailsItselfCountsAsARefusal() = runTest {
    val answer = CompletableDeferred<Result<Unit>>()
    val cooking =
        ScriptedCooking(mapOf("soup" to listOf(milk)), mapOf("milk" to ItemWrite.Queued(answer)))
    val actions = opened(cooking)
    actions.confirm()
    answer.completeExceptionally(IllegalStateException("lost"))
    runCurrent()
    assertEquals(listOf("Milk"), actions.state.value.notEatenNames)
  }

  @Test
  fun aLateRefusalIsReportedEvenAfterAReset() = runTest {
    val answer = CompletableDeferred<Result<Unit>>()
    val cooking =
        ScriptedCooking(mapOf("soup" to listOf(milk)), mapOf("milk" to ItemWrite.Queued(answer)))
    val actions = opened(cooking)
    actions.confirm()
    runCurrent()
    actions.reset()
    answer.complete(Result.failure(IllegalStateException("denied")))
    runCurrent()
    assertEquals(listOf("Milk"), actions.state.value.notEatenNames)
  }

  @Test
  fun closingTheOwnerStopsWaitingWithoutReportingARefusal() = runTest {
    val answer = CompletableDeferred<Result<Unit>>()
    val cooking =
        ScriptedCooking(mapOf("soup" to listOf(milk)), mapOf("milk" to ItemWrite.Queued(answer)))
    val owner = CoroutineScope(coroutineContext + Job())
    val actions = RecipeCookingActions(owner, cooking, loaded)
    runCurrent()
    actions.start()
    runCurrent()
    actions.confirm()
    runCurrent()
    owner.cancel()
    runCurrent()
    answer.complete(Result.failure(IllegalStateException("denied")))
    runCurrent()
    assertTrue(actions.state.value.notEatenNames.isEmpty())
    assertTrue(answer.isCompleted)
  }

  @Test
  fun dismissClosesWithoutMarkingAndKeepsTheLastMessage() = runTest {
    val cooking = fake()
    val actions = opened(cooking)
    actions.toggle("eggs-1", false)
    actions.confirm()
    runCurrent()
    actions.start()
    runCurrent()
    assertNull("opening the sheet clears the last message", actions.state.value.eatenCount)
    actions.dismiss()
    runCurrent()
    assertEquals(listOf(setOf("milk")), cooking.eaten)
    assertNull(actions.state.value.sheet)
  }

  @Test
  fun resetClosesTheSheetAndClearsTheMessage() = runTest {
    val cooking = fake()
    val actions = opened(cooking)
    actions.confirm()
    runCurrent()
    assertEquals(2, actions.state.value.eatenCount)
    actions.start()
    runCurrent()
    actions.reset()
    runCurrent()
    val state = actions.state.value
    assertNull(state.sheet)
    assertNull(state.eatenCount)
    assertTrue(state.notEatenNames.isEmpty())
  }

  @Test
  fun theOpenSheetOutlivesTheDetailsAndCanStillConfirm() = runTest {
    val cooking = fake()
    val actions = opened(cooking)
    loaded.value = null
    runCurrent()
    assertEquals(listOf(eggs, laterEggs, milk), actions.state.value.sheet?.items)
    actions.confirm()
    runCurrent()
    assertEquals(listOf(setOf("eggs-1", "milk")), cooking.eaten)
    assertFalse("no button without loaded details", actions.state.value.canCook)
  }

  @Test
  fun anotherRecipeNeverShowsThePreviousRecipesFood() = runTest {
    val cooking =
        object : RecipeCooking {
          override fun usedItems(recipeId: String): Flow<List<CookingItem>> =
              if (recipeId == "soup") flowOf(listOf(eggs)) else flow { awaitCancellation() }

          override fun markEaten(itemIds: Collection<String>) = emptyMap<String, ItemWrite>()
        }
    val actions = actions(cooking)
    assertTrue(actions.state.value.canCook)
    loaded.value = "stew"
    runCurrent()
    assertFalse(actions.state.value.canCook)
    actions.start()
    runCurrent()
    assertNull(actions.state.value.sheet)
  }

  @Test
  fun keepingLastKnownKeepsNamesThroughEmptySets() = runTest {
    val names =
        flowOf(emptySet(), setOf("eggs"), emptySet(), setOf("eggs"), setOf("milk"))
            .keepingLastKnown()
            .toList()
    assertEquals(listOf(emptySet(), setOf("eggs"), setOf("milk")), names)
  }

  @Test
  fun keepingLastKnownFollowsALiveSource() = runTest {
    val source = MutableStateFlow(setOf("eggs"))
    val seen = mutableListOf<Set<String>>()
    backgroundScope.launch { source.keepingLastKnown().collect { seen += it } }
    runCurrent()
    source.value = emptySet()
    runCurrent()
    source.value = setOf("milk")
    runCurrent()
    assertEquals(listOf(setOf("eggs"), setOf("milk")), seen)
  }
}
