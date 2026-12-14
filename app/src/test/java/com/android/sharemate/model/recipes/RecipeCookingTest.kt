// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.ItemWrite
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeCookingTest {
  private val household = "h1"
  private val user = "u1"

  private fun item(
      id: String,
      name: String,
      expiresDay: Long? = null,
      status: ItemStatus = ItemStatus.ACTIVE,
      quantity: Int = 1,
      sharing: ItemSharing = ItemSharing.SHARED,
      ownerId: String = "other",
      householdId: String = household,
  ) =
      Item(
          id = id,
          name = name,
          ownerId = ownerId,
          householdId = householdId,
          expirationDate = expiresDay?.let { Date(it * DAY_MILLIS) },
          quantity = quantity,
          status = status,
          sharing = sharing)

  private val fridge = FakeItemRepository()

  private fun cooking(names: Flow<Set<String>>) =
      FridgeRecipeCooking(fridge, household, user, { names })

  private fun cooking(fridgeItems: List<Item>, names: Set<String>): FridgeRecipeCooking {
    fridge.emitItems(fridgeItems)
    return cooking(flowOf(names))
  }

  @Test
  fun usedItemsMatchTheNormalizedNameSoonestExpiryFirst() = runTest {
    val fridgeItems =
        listOf(
            item("rice", "Rice"),
            item("milk-late", " Milk ", expiresDay = 20),
            item("milk-soon", "MILK", expiresDay = 10),
            item("bread", "bread", expiresDay = 1))

    val used = cooking(fridgeItems, setOf("milk", "rice")).usedItems("12").first()

    assertEquals(listOf("milk-soon", "milk-late", "rice"), used.map { it.id })
    assertEquals(listOf("MILK", "Milk", "Rice"), used.map { it.name })
    assertEquals(listOf("milk", "milk", "rice"), used.map { it.ingredient })
    assertEquals(listOf(household), fridge.requestedHouseholdIds.distinct())
    assertEquals(listOf(user), fridge.requestedUserIds.distinct())
  }

  @Test
  fun onlyItemsTheUserCanStillUseAreListed() = runTest {
    val fridgeItems =
        listOf(
            item("shared", "milk"),
            item("mine", "milk", sharing = ItemSharing.PERSONAL, ownerId = user),
            item("theirs", "milk", sharing = ItemSharing.PERSONAL, ownerId = "other"),
            item("eaten", "milk", status = ItemStatus.EATEN),
            item("discarded", "milk", status = ItemStatus.DISCARDED),
            item("empty", "milk", quantity = 0),
            item("elsewhere", "milk", householdId = "h2"))

    val used = cooking(fridgeItems, setOf("milk")).usedItems("12").first()

    assertEquals(setOf("shared", "mine"), used.map { it.id }.toSet())
  }

  @Test
  fun unknownMatchesListNothing() = runTest {
    assertTrue(cooking(listOf(item("milk", "milk")), emptySet()).usedItems("12").first().isEmpty())
  }

  @Test
  fun unreadableFridgeListsNothing() = runTest {
    fridge.readFailure = IllegalStateException("denied")

    assertTrue(
        cooking(listOf(item("milk", "milk")), setOf("milk")).usedItems("12").first().isEmpty())
  }

  @Test
  fun itemsFollowTheFridge() =
      runTest(UnconfinedTestDispatcher()) {
        val cooking =
            cooking(listOf(item("milk", "milk"), item("rice", "rice")), setOf("milk", "rice"))
        val seen = mutableListOf<List<String>>()
        val job = launch {
          cooking.usedItems("12").take(2).toList().forEach { seen += it.map { c -> c.id } }
        }

        fridge.emitItems(
            listOf(item("milk", "milk", status = ItemStatus.EATEN), item("rice", "rice")))
        job.join()

        assertEquals(listOf(listOf("milk", "rice"), listOf("rice")), seen)
      }

  @Test
  fun itemsFollowTheMatchedNames() =
      runTest(UnconfinedTestDispatcher()) {
        fridge.emitItems(listOf(item("milk", "milk")))
        val names = MutableStateFlow(setOf("milk"))
        val seen = mutableListOf<List<String>>()
        val job = launch {
          cooking(names).usedItems("12").take(2).toList().forEach { seen += it.map { c -> c.id } }
        }

        // The suggestion is replaced or the live result is lost.
        names.value = emptySet()
        job.join()

        assertEquals(listOf(listOf("milk"), emptyList<String>()), seen)
      }

  @Test
  fun markEatenWritesEachItemOnceAndReportsEveryOutcome() {
    val cooking = cooking(listOf(item("milk", "milk"), item("rice", "rice")), setOf("milk"))

    val results = cooking.markEaten(listOf("milk", "rice", "milk", "gone"))

    assertEquals(
        listOf("milk" to ItemStatus.EATEN, "rice" to ItemStatus.EATEN, "gone" to ItemStatus.EATEN),
        fridge.statusChanges)
    assertEquals(listOf("milk", "rice", "gone"), results.keys.toList())
    assertTrue(results.getValue("milk") is ItemWrite.Queued)
    assertTrue(results.getValue("rice") is ItemWrite.Queued)
    assertTrue(results.getValue("gone") is ItemWrite.Rejected)
  }

  @Test
  fun refusedOrFailingWriteIsReportedNotSkipped() {
    val cooking = cooking(listOf(item("milk", "milk")), setOf("milk"))
    fridge.statusFailure = IllegalStateException("refused")
    assertTrue(cooking.markEaten(listOf("milk")).getValue("milk") is ItemWrite.Rejected)

    fridge.statusFailure = null
    fridge.statusException = IllegalStateException("crash")
    val thrown = cooking.markEaten(listOf("milk")).getValue("milk")
    assertEquals("crash", (thrown as ItemWrite.Rejected).cause.message)
  }

  @Test
  fun cancellationIsNeverTurnedIntoARejection() {
    val cooking = cooking(listOf(item("milk", "milk")), setOf("milk"))
    fridge.statusException = CancellationException("left")

    assertThrows(CancellationException::class.java) { cooking.markEaten(listOf("milk")) }
  }

  @Test
  fun serverRefusalReachesTheCallerThroughTheConfirmation() = runTest {
    val cooking = cooking(listOf(item("milk", "milk")), setOf("milk"))
    fridge.statusConfirmation = CompletableDeferred(Result.failure(IllegalStateException("denied")))

    val write = cooking.markEaten(listOf("milk")).getValue("milk") as ItemWrite.Queued

    assertTrue(write.confirmation.await().isFailure)
  }

  @Test
  fun noCookingUsesNothingAndRejectsEveryItem() = runTest {
    assertTrue(NoRecipeCooking.usedItems("12").first().isEmpty())
    val results = NoRecipeCooking.markEaten(listOf("a", "a", "b"))
    assertEquals(listOf("a", "b"), results.keys.toList())
    assertTrue(results.values.all { it is ItemWrite.Rejected })
  }

  @Test
  fun defaultSelectionTakesTheSoonestItemOfEachIngredient() {
    val items =
        listOf(
            CookingItem("milk-soon", "milk", "milk", Date(1)),
            CookingItem("milk-late", "milk", "milk", Date(2)),
            CookingItem("rice", "rice", "rice", null))

    assertEquals(setOf("milk-soon", "rice"), defaultCookedItems(items))
    assertTrue(defaultCookedItems(emptyList()).isEmpty())
  }

  @Test
  fun suggestionKeepsTheRequestNamesTheProviderMatched() = runTest {
    val fresh =
        listOf("rice", "milk", "eggs").map {
          IngredientWithExpiry(
              AvailableIngredient(it, it, null), IngredientExpiryStatus.NOT_EXPIRED_YET)
        }

    val matched = suggestion(fresh, mapOf("matchedIngredientIndexesV1" to listOf(0, 2)))
    val legacy = suggestion(fresh, emptyMap())
    val invalid = suggestion(fresh, mapOf("matchedIngredientIndexesV1" to listOf(2, 0)))

    // Request names are sorted: eggs, milk, rice.
    assertEquals(listOf("eggs", "rice"), matched.matchedIngredientNames)
    assertTrue(legacy.matchedIngredientNames.isEmpty())
    assertTrue(invalid.matchedIngredientNames.isEmpty())
  }

  private suspend fun suggestion(
      fresh: List<IngredientWithExpiry>,
      extra: Map<String, Any>,
  ): RecipeSuggestion {
    val row =
        mapOf(
            "id" to "1",
            "title" to "Rice pudding",
            "matchingIngredientCount" to 2,
            "missingIngredientCount" to 0) + extra
    val repository =
        FirebaseRecipeRepository(
            { fresh }, { mapOf("recipes" to listOf(row)) }, diagnostic = { _, _ -> })
    return (repository.suggestRecipes() as RecipeRequestResult.Success).recipes.single()
  }

  private companion object {
    const val DAY_MILLIS = 86_400_000L
  }
}
