// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.ItemStatus
import java.util.Date
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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

  private fun cooking(
      fridge: List<Item>,
      names: Set<String>,
      eaten: MutableList<String> = mutableListOf(),
  ) = FridgeRecipeCooking(flowOf(fridge), household, user, { flowOf(names) }, { eaten += it })

  @Test
  fun usedItemsMatchTheNormalizedNameSoonestExpiryFirst() = runTest {
    val fridge =
        listOf(
            item("rice", "Rice"),
            item("milk-late", " Milk ", expiresDay = 20),
            item("milk-soon", "MILK", expiresDay = 10),
            item("bread", "bread", expiresDay = 1))

    val used = cooking(fridge, setOf("milk", "rice")).usedItems("12").first()

    assertEquals(listOf("milk-soon", "milk-late", "rice"), used.map { it.id })
    assertEquals(listOf("MILK", "Milk", "Rice"), used.map { it.name })
    assertEquals(listOf("milk", "milk", "rice"), used.map { it.ingredient })
  }

  @Test
  fun onlyItemsTheUserCanStillUseAreListed() = runTest {
    val fridge =
        listOf(
            item("shared", "milk"),
            item("mine", "milk", sharing = ItemSharing.PERSONAL, ownerId = user),
            item("theirs", "milk", sharing = ItemSharing.PERSONAL, ownerId = "other"),
            item("eaten", "milk", status = ItemStatus.EATEN),
            item("discarded", "milk", status = ItemStatus.DISCARDED),
            item("empty", "milk", quantity = 0),
            item("elsewhere", "milk", householdId = "h2"))

    val used = cooking(fridge, setOf("milk")).usedItems("12").first()

    assertEquals(setOf("shared", "mine"), used.map { it.id }.toSet())
  }

  @Test
  fun unknownMatchesListNothing() = runTest {
    assertTrue(cooking(listOf(item("milk", "milk")), emptySet()).usedItems("12").first().isEmpty())
  }

  @Test
  fun unreadableFridgeListsNothing() = runTest {
    val failing =
        FridgeRecipeCooking(
            flow { throw IllegalStateException("denied") },
            household,
            user,
            { flowOf(setOf("milk")) },
            {})

    assertTrue(failing.usedItems("12").first().isEmpty())
  }

  @Test
  fun itemsFollowTheFridge() =
      runTest(UnconfinedTestDispatcher()) {
        val fridge = MutableStateFlow(listOf(item("milk", "milk"), item("rice", "rice")))
        val cooking =
            FridgeRecipeCooking(fridge, household, user, { flowOf(setOf("milk", "rice")) }, {})
        val seen = mutableListOf<List<String>>()
        val job = launch {
          cooking.usedItems("12").take(2).toList().forEach { seen += it.map { c -> c.id } }
        }

        fridge.value = listOf(item("milk", "milk", status = ItemStatus.EATEN), item("rice", "rice"))
        job.join()

        assertEquals(listOf(listOf("milk", "rice"), listOf("rice")), seen)
      }

  @Test
  fun markEatenMarksEachItemOnce() {
    val eaten = mutableListOf<String>()

    cooking(emptyList(), emptySet(), eaten).markEaten(listOf("a", "b", "a"))

    assertEquals(listOf("a", "b"), eaten)
  }

  @Test
  fun noCookingUsesAndMarksNothing() = runTest {
    assertTrue(NoRecipeCooking.usedItems("12").first().isEmpty())
    NoRecipeCooking.markEaten(listOf("a"))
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
