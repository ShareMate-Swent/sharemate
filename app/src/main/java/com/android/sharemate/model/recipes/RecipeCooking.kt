// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.ItemWrite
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

  /**
   * Marks [itemIds] as eaten and returns the outcome of each distinct id, so the caller can tell
   * the user about every item that was not changed: [ItemWrite.Rejected] when nothing was
   * submitted, or [ItemWrite.Queued], whose confirmation reports a refusal by the server. A queued
   * write is applied locally at once and sent when online.
   */
  fun markEaten(itemIds: Collection<String>): Map<String, ItemWrite>
}

/** No fridge: nothing is used, and marking an item is rejected rather than silently skipped. */
object NoRecipeCooking : RecipeCooking {
  override fun usedItems(recipeId: String): Flow<List<CookingItem>> = flowOf(emptyList())

  override fun markEaten(itemIds: Collection<String>): Map<String, ItemWrite> =
      itemIds.distinct().associateWith { ItemWrite.Rejected(IllegalStateException(NO_FRIDGE)) }

  private const val NO_FRIDGE = "No fridge to mark the item in"
}

/**
 * Finds a recipe's food in the current fridge by the names the recipe service matched, so an item
 * eaten, discarded or deleted since the suggestion (on any device) is never listed, and marks it as
 * eaten through [items].
 *
 * Writes use [ItemRepository.setItemStatus]: a Firestore `update()` of the status with
 * `lastEditedBy`/`lastEditedAt`, queued offline, which the rules refuse for an item that is no
 * longer active. Unlike eating from the fridge screen, no household chat activity is posted.
 *
 * @param items The fridge; its items are read from the local cache.
 * @param householdId Household whose fridge is used.
 * @param userId User cooking; only shared items and their own personal items are used.
 * @param matchedNames The normalized fridge names a recipe uses, from its live suggestion.
 */
class FridgeRecipeCooking(
    private val items: ItemRepository,
    private val householdId: String,
    private val userId: String,
    private val matchedNames: (String) -> Flow<Set<String>>,
) : RecipeCooking {
  override fun usedItems(recipeId: String): Flow<List<CookingItem>> =
      combine(fridgeOrEmpty(), matchedNames(recipeId)) { fridge, names -> fridge.usedBy(names) }
          .distinctUntilChanged()

  /**
   * The fridge, or an empty one once it cannot be read (offline first read, lost membership), so
   * the recipe details never fail on it. `catch` rethrows the collector's own cancellation.
   */
  private fun fridgeOrEmpty(): Flow<List<Item>> =
      items.getFridgeItems(householdId, userId).catch { emit(emptyList()) }

  override fun markEaten(itemIds: Collection<String>): Map<String, ItemWrite> =
      itemIds.distinct().associateWith(::markOneEaten)

  private fun markOneEaten(itemId: String): ItemWrite =
      try {
        items.setItemStatus(itemId, ItemStatus.EATEN)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        ItemWrite.Rejected(failure)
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
        .sortedWith(
            compareBy<CookingItem, Date?>(nullsLast<Date>()) { it.expirationDate }
                .thenBy { it.name }
                .thenBy { it.id })
  }
}

/**
 * The items preselected when the user says they cooked a recipe: one per ingredient, the one that
 * expires first, since a recipe rarely uses two stocks of the same food. [items] must be sorted
 * soonest expiry first, as [RecipeCooking.usedItems] gives them.
 */
fun defaultCookedItems(items: List<CookingItem>): Set<String> =
    items.distinctBy { it.ingredient }.mapTo(mutableSetOf()) { it.id }
