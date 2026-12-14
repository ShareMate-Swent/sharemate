// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.item.Item
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/**
 * A fridge item that a recipe uses.
 *
 * @property id Fridge item id.
 * @property name Name shown in the fridge.
 * @property ingredient Normalized name the recipe matched; items with the same one are the same
 *   ingredient.
 * @property expirationDate Expiry day, or null when unknown.
 */
data class CookingItem(
    val id: String,
    val name: String,
    val ingredient: String,
    val expirationDate: Date?,
)

/** What the recipe details need from the fridge to mark the food of a cooked recipe as eaten. */
interface RecipeCooking {
  /**
   * The active fridge items that recipe [recipeId] uses, soonest expiry first, updated as the
   * fridge changes. Empty when the recipe's fridge food is unknown or the fridge cannot be read.
   */
  fun usedItems(recipeId: String): Flow<List<CookingItem>>

  /** Marks [itemIds] as eaten; each write is queued like any fridge edit, so it works offline. */
  fun markEaten(itemIds: Collection<String>)
}

/** No fridge: nothing is used and nothing is marked. */
object NoRecipeCooking : RecipeCooking {
  override fun usedItems(recipeId: String): Flow<List<CookingItem>> = flowOf(emptyList())

  override fun markEaten(itemIds: Collection<String>) = Unit
}

/**
 * Finds a recipe's food in the current fridge by the names the recipe service matched, so an item
 * eaten, discarded or deleted since the suggestion (on any device) is never listed.
 *
 * @param items The fridge items [userId] can see in [householdId], from the local cache.
 * @param matchedNames The normalized fridge names a recipe uses, from its live suggestion.
 * @param markItemEaten Marks one item as eaten through the fridge's own flow, which also posts the
 *   household chat activity and explains a refused write.
 */
class FridgeRecipeCooking(
    private val items: Flow<List<Item>>,
    private val householdId: String,
    private val userId: String,
    private val matchedNames: (String) -> Flow<Set<String>>,
    private val markItemEaten: (String) -> Unit,
) : RecipeCooking {
  override fun usedItems(recipeId: String): Flow<List<CookingItem>> =
      combine(items, matchedNames(recipeId)) { fridge, names -> fridge.usedBy(names) }
          .catch { failure ->
            if (failure is CancellationException) throw failure
            emit(emptyList())
          }
          .distinctUntilChanged()

  override fun markEaten(itemIds: Collection<String>) {
    itemIds.distinct().forEach(markItemEaten)
  }

  private fun List<Item>.usedBy(names: Set<String>): List<CookingItem> {
    if (names.isEmpty()) return emptyList()
    return recipeUsableItems(householdId, userId)
        .mapNotNull { item ->
          val ingredient = normalizeRecipeIngredientName(item.name)
          if (ingredient in names)
              CookingItem(item.id, item.name.trim(), ingredient, item.expirationDate)
          else null
        }
        .sortedWith(SOONEST_EXPIRY_FIRST)
  }

  private companion object {
    val SOONEST_EXPIRY_FIRST: Comparator<CookingItem> =
        compareBy<CookingItem, Date?>(nullsLast<Date>()) { it.expirationDate }
            .thenBy { it.name }
            .thenBy { it.id }
  }
}

/**
 * The items preselected when the user says they cooked a recipe: one per ingredient, the one that
 * expires first, since a recipe rarely uses two stocks of the same food. [items] must be sorted
 * soonest expiry first, as [RecipeCooking.usedItems] gives them.
 */
fun defaultCookedItems(items: List<CookingItem>): Set<String> =
    items.distinctBy { it.ingredient }.mapTo(mutableSetOf()) { it.id }
